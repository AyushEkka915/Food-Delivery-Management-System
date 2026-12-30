# Hybrid delivery assignment schema foundation (V5)

V5 is an additive schema change for assignment attempts and durable open-pool releases. V1–V4 remain the historical source migrations and must not be edited.

## Assignment attempts

`delivery_assignments` is the append-only attempt history. `attempt_no` is unique per order. Legacy rows receive attempt 1 and retain a null source because their origin is not recorded. New attempts use `MANAGER` or `OPEN_POOL`. Manager offers store an absolute response deadline; timeout and optional decline reason are stored on the attempt. The existing `order_id` unique key is removed only after unique generated active-order and active-partner keys are in place.

The active generated-key status set is `ASSIGNED`, `ACCEPTED`, and `PICKED_UP`, matching `DeliveryAssignmentStatus.isActive()`. Non-active attempts yield NULL keys, allowing any number of historical rows while the unique indexes permit only one active attempt per order and partner. The legacy `uk_delivery_assignments_order` key is removed as the final V5 DDL operation, after all replacement keys and pool DDL are installed.

Manager-offer acceptance must be checked against `response_deadline_at` while the assignment is locked. The domain rejects timestamps at or after a recorded deadline; the future orchestration service must still perform its authoritative current-time check under that lock.

`DeliveryPartner.location_updated_at` is separate from inherited `updated_at`; legacy location freshness remains unknown until a location update is received.

## Pool releases

`delivery_order_pool` contains one durable row per release generation. Each release snapshots its expiry, radius, and restaurant coordinates. The unique generated `open_order_id` prevents two open releases for the same order while retaining claimed, expired, and closed history. A composite restrictive foreign key ensures a claimed assignment belongs to the same order.

Pool status, radius (1.00–15.00 km), release number, coordinates, expiry order, and claim-state consistency are validated by the Java domain layer. No CHECK constraint is used because the repository does not pin a MySQL 8.0.16 minimum.

Cancellation preserves pool-release history. An `OPEN` release may transition to `CLOSED` without deleting or rewriting its release snapshots. A `CLAIMED` release remains `CLAIMED`; its `claimed_assignment_id` and `claimed_at` remain auditable while cancellation changes the associated active assignment to `CANCELLED`. A claimed release is never reopened.

## Configuration defaults

Configured under `delivery`:

- Assignment response timeout: 120 seconds.
- Open-pool radius: 3.00 km, accepted range 1–15 km.
- Open-pool lifetime: 30 minutes.
- Polling interval: 10 seconds.
- Pool page size: 20 default, 50 maximum.
- Partner location freshness: 300 seconds.

The entity layer snapshots deadlines, expiry, radius, and pickup coordinates so configuration changes apply to future operations, not existing offers or releases.

## Operational note

V5 was applied to and verified against the isolated MySQL test database in the earlier schema-verification batch. Before production rollout, inspect active assignment data against the per-partner uniqueness rule. Do not rewrite or delete conflicting history automatically. Production migration execution remains a separate deployment action.

## Manager private delivery-partner offers (Batch 7.0.4.9.1)

Restaurant managers create an offer with `POST /api/v1/restaurants/me/orders/{orderId}/delivery-offers` and a body containing only `deliveryPartnerId`. The controller requires `ROLE_RESTAURANT`; the service independently locks the authenticated user's database row and rechecks that the account is active and still has the `RESTAURANT` role. The order is loaded using its restaurant-owner-scoped pessimistic lock, so another manager receives the same `ORDER_NOT_FOUND` response as an unknown order.

The selected partner must exist, have status `APPROVED`, be online (`is_available=true`), have a current location, and have a non-future `location_updated_at` no older than `delivery.partner.location-max-age-seconds` (default 300 seconds). A separate manager-offer radius is not configured in this project, so the private offer does not apply the open-pool radius or claim a distance check. Open-pool radius remains a separately configured and snapshotted rule.

Within one transaction the lock order is: actor user row, owner-scoped order row, selected partner row, then active assignment rows. Active assignment queries reject a busy order or partner. The next attempt number comes from retained assignment history. The initial offer changes `READY_FOR_PICKUP` to `ASSIGNED` and writes one `RESTAURANT` order-status history event. If the order is already `ASSIGNED` after a prior inactive attempt, a manager may create a new numbered offer without creating a duplicate order-status event. The new attempt uses source `MANAGER`, status `ASSIGNED`, and a response deadline derived from `delivery.assignment.response-timeout-seconds` (default 120 seconds). Assignment and history persistence failures propagate and roll back with the transaction.

The response contains assignment/order/partner identifiers, status, attempt number, response deadline, and creation time. It does not include customer contact or delivery-address data. Before creating a new private offer, the manager service locks any existing OPEN pool release after the order, partner, and assignment checks and closes that release in the same transaction. Closed and claimed pool history is retained. Expected conflicts include `ORDER_NOT_READY_FOR_PICKUP`, `ORDER_ALREADY_ASSIGNED`, `DELIVERY_PARTNER_NOT_APPROVED`, `DELIVERY_PARTNER_UNAVAILABLE`, `DELIVERY_PARTNER_BUSY`, and `DELIVERY_PARTNER_LOCATION_STALE`; manager access to a foreign order returns `ORDER_NOT_FOUND`.

Offline unit and controller tests cover manager-offer validation, role restrictions, eligibility, attempt numbering, deadlines, history, and failure propagation. They do not prove real MySQL lock scheduling or concurrent dispatch behavior; the generated V5 unique indexes remain the final database protection and must be exercised by a separately authorized integration/concurrency test before relying on that guarantee operationally. Timeout processing and pool release are implemented; pool polling and customer-visible tracking remain deferred.

## Delivery-partner private-offer actions (Batch 7.0.4.9.2)

An authenticated `ROLE_DELIVERY_PARTNER` can list actionable offers with `GET /api/v1/delivery-partners/me/offers?page=0&size=20`, accept with `POST /api/v1/delivery-partners/me/offers/{assignmentId}/accept`, and decline with `POST /api/v1/delivery-partners/me/offers/{assignmentId}/decline`. The list defaults to 20 and caps at 50. It contains only that database user's ASSIGNED attempts whose response deadline is strictly later than the current Asia/Kolkata time. Its response includes assignment/order identifiers, attempt state and timestamps only; customer phone, email and address are not exposed.

Accept and decline derive the partner from the authenticated database user, require an active account and the current `DELIVERY_PARTNER` database role, and scope the assignment lookup to that user's partner record. Acceptance additionally requires an APPROVED, available partner, an ASSIGNED order, and an unexpired deadline. Acceptance at or after the deadline returns `DELIVERY_OFFER_EXPIRED`; this request does not mutate the attempt to TIMED_OUT. A previously declined or accepted attempt cannot be acted on again. Decline accepts an omitted reason or a nonblank reason up to 255 characters, records DECLINED and releases active-assignment status without changing order, stock, payment or order-status history.

Mutating partner requests use the shared row-lock convention: lock authenticated user, discover the owned offer's order ID with a scoped nonlocking read, then lock order, partner, and finally re-read/lock the partner-scoped assignment. This matches manager dispatch's order → partner → assignment ordering after its actor lock. Assignment status is revalidated after locking. The offer-list query is a bounded DTO projection and excludes expired rows. Timeout state processing remains deferred to Batch 7.0.4.9.3; until that work transitions expired attempts, they remain active in storage and can continue blocking a replacement offer even though they are hidden from the actionable list.

Administrator cancellation of an order with an active `ASSIGNED` or `ACCEPTED` delivery attempt closes that same attempt as `CANCELLED` in the order-cancellation transaction. It also locks and closes any OPEN pool release after assignment cleanup. The attempt row and every pool generation remain retained; no assignment or pool record is deleted or replaced. The cancellation path follows the lock order actor user → order → partner → assignment → OPEN pool row, then performs the existing inventory restoration, COD payment, order-status, and single order-history changes in the same transaction. Persistence or history failures propagate so the transaction can roll back. An active `PICKED_UP` assignment is deliberately not cancelled: the existing `DeliveryAssignment.cancel()` domain rule rejects it, and the admin endpoint returns HTTP 409 `ACTIVE_DELIVERY_AFTER_PICKUP`. Cancellation after pickup requires a separate delivery-recovery policy; no status bypass is used.

Declining an offer captures one authoritative `Clock` instant, converts it to the market timezone (`Asia/Kolkata`), and uses that same value for both deadline validation and `declinedAt`. The deadline is exclusive: equality is expired. Decline does not transition the order or create order-status history.

## Private-offer timeout processing (Batch 7.0.4.9.3)

The scheduled timeout processor selects only `MANAGER` attempts in `ASSIGNED` state with a non-null response deadline at or before the scan time. It reads at most `delivery.assignment.timeout-processor-batch-size` candidates per tick (default 100), ordered by assignment ID within a sweep. The scan interval is `delivery.assignment.timeout-processor-interval-millis` (default 5000 ms; values below 1000 ms are invalid). These are bounded polling defaults and can be overridden through normal Spring configuration.

Each candidate is rechecked and changed in its own `REQUIRES_NEW` transaction. The scheduler lock order is order → partner → assignment; no user row is needed because this is a system operation. It is compatible with manager offers, partner accept/decline, and administrator cancellation, whose lock suffix is also order → partner → assignment. The worker captures one authoritative `Clock` instant after acquiring locks and uses it for the deadline decision and `timed_out_at`. Equality with the deadline is expired. `DeliveryAssignment.timeOut()` enforces MANAGER source, ASSIGNED status, and elapsed deadline before setting `TIMED_OUT`, which frees active generated-key eligibility without deleting the attempt.

The processor uses a bounded keyset sweep, not offset pagination. At sweep start it captures the current maximum assignment ID, then queries due offers with IDs greater than its in-memory cursor and no greater than that fixed high-water mark. The cursor advances past every selected candidate, including failures, so repeated early failures cannot occupy every batch. When the sweep reaches the end (or finds no further due candidates), it resets; the next sweep retries failed eligible rows and picks up rows that became due or were created meanwhile. Cursor state is constant-size, local to each processor instance, and resets safely on restart. Multiple instances may scan the same rows, but the row-lock/recheck transaction makes duplicate work harmless. The fixed high-water mark prevents a continuous stream of new higher IDs from extending the current sweep indefinitely.

If acceptance commits first, the timeout worker sees the locked `ACCEPTED` state and skips it. If timeout locks and transitions the assignment first, a later acceptance sees `TIMED_OUT` and is rejected by the existing actionable-state check. Order status/history, inventory, payment, COD, and cart state are unchanged; pool release is handled independently by Batch 7.0.4.9.4. A failed row transaction is rolled back, counted and logged by assignment ID and exception type, while later records in the batch continue. That row is eligible for retry on a later sweep. The processor exposes batch counts for candidates, timed-out, skipped, and failed records.

## Declined/timed-out offer release to the open pool (Batch 7.0.4.9.4)

A separate scheduled release processor discovers only orders still `ASSIGNED` whose latest `MANAGER` assignment attempt is `DECLINED` or `TIMED_OUT`, with no active assignment and no existing `OPEN` pool entry. It does not run inside partner decline or timeout transactions, so pool-release failures cannot roll back those completed actions. Each candidate is released by a separate `REQUIRES_NEW` worker transaction. The worker locks the order, locks the involved partner rows in ascending ID order, locks the assignment rows in ascending ID order, re-reads the latest manager attempt and active assignment, then locks/checks the order's open pool row before inserting. The order and attempt histories are not changed; attempts and closed/expired pool records are retained.

The bounded keyset sweep uses the assignment ID as its cursor and a per-sweep maximum-ID boundary. It advances past selected candidates before processing; failures are counted and logged, do not block later rows, and are eligible for retry on a later sweep. Each application instance has its own cursor. Concurrent instances may select the same candidate, but the order lock serializes compliant release workers and the V5 generated unique open-order key remains the final duplicate guard. A commit-time persistence exception is counted as a failure after the independent worker transaction rolls back. Repeated missing/invalid-coordinate warnings are deduplicated in memory per assignment and reason, with a bounded 2048-entry cache; scanning and retry behavior is unchanged.

The scan interval is `delivery.assignment.pool-release-processor-interval-millis` (default 5000 ms; values below 1000 ms are invalid), and the batch size is `delivery.assignment.pool-release-processor-batch-size` (default 100; allowed range 1–500). A new pool row snapshots the configured radius, currently defaulting to 3 km, and expires 30 minutes after release. Restaurant coordinates are copied from the current restaurant location. Missing or invalid coordinates produce an observable skip and no pool row. The worker does not change order status/history, inventory, payment, COD, or cart state. Timeout and decline remain separate attempt state changes; open-pool release creates no assignment. MySQL lock scheduling and generated-key enforcement still require separately authorized integration verification.

## Open-pool expiration (Batch 7.0.4.9.5A)

Expired pool generations are transitioned from `OPEN` to `EXPIRED` by a bounded scheduler, not by discovery or other GET requests. Eligibility is rechecked after locking the associated order and then the specific `OPEN` pool row; expiry is inclusive (`expires_at <= decision time`). Each candidate runs in its own `REQUIRES_NEW` transaction, and the existing `DeliveryOrderPool.expire()` domain method preserves the generation and snapshots while recording `closed_at`. The worker does not change order status, assignments, inventory, payment, COD, or cart state. The scan interval is `delivery.assignment.pool-expiration-processor-interval-millis` (default 5000 ms; minimum 1000 ms); batch size is `delivery.assignment.pool-expiration-processor-batch-size` (default 100; range 1–500). Candidates are scanned by ascending pool ID with a fixed per-sweep high-water mark; failures are retried on a later sweep. As with other workers, transaction and locking behavior must be verified against isolated MySQL before relying on concurrency guarantees.

## Partner open-pool discovery (Batch 7.0.4.9.5B.3)

`GET /api/v1/delivery-partners/me/open-orders?page=0&size=20` is a read-only, `ROLE_DELIVERY_PARTNER` endpoint. It derives the partner from the authenticated principal, then rechecks that the account is active, the persisted partner profile is `APPROVED`, online, located, and location-fresh within `delivery.partner.location-max-age-seconds` (default 300 seconds). A partner with an active `ASSIGNED`, `ACCEPTED`, or `PICKED_UP` assignment cannot discover pool orders. The response contains only pool-entry ID, distance, snapshotted radius, release time, and expiry time; it excludes customer identity, contact data, delivery address, and private notes.

Discovery builds a conservative 15 km bounding box around the persisted partner location, then applies the exact Haversine distance against each pool record's snapshotted radius. It never uses the current configured radius for final eligibility. It does not lock, reserve, claim, or mutate a pool row, order, assignment, inventory, payment, cart, or status history.

The endpoint uses a signed opaque `continuationToken` for pages after page zero. Page zero without a token explicitly starts a fresh traversal and captures a pool-ID high-water mark. A continuation token binds the page number, page size, authenticated user ID, high-water ID, and composite raw cursor. Its timestamp is an ISO local date-time string preserving full database microsecond precision. Tokens are signed with HS256 using the existing application JWT key, expire after 30 minutes, and are limited to 2048 characters. The `typ` claim separates discovery purpose from access-token validation; the token is traversal state and never grants authorization. Pagination is advisory: `hasNext=true` means additional raw candidates may exist, not that another exact-distance result is guaranteed. Pool eligibility can change between requests, a high-water ID is not a commit-order snapshot, and a fresh page-zero traversal can reveal records absent from an earlier traversal. The service advances from each raw repository candidate, including candidates rejected by exact distance filtering, and performs at most five raw candidate queries per response. A short response does not prove that no future eligible pool order exists.

### Atomic pool claim (Batch 7.0.4.9.5C)

An authenticated `ROLE_DELIVERY_PARTNER` claims an entry with `POST /api/v1/delivery-partners/me/open-orders/{poolEntryId}/claim`; the request has no body. The partner user ID comes only from the authenticated principal. A successful response returns pool-entry ID, order ID, assignment ID, attempt number, assignment status, and acceptance timestamp. It does not return customer contact details or delivery address.

The service revalidates the active user and database role, approved/available partner profile, fresh valid location (maximum age from `delivery.partner.location-max-age-seconds`, default 300 seconds), snapshotted pool radius, order state, pool status and expiry. The transactional lock sequence is actor user → order → all involved partner rows in ascending ID order → active assignment rows in ascending ID order → pool row. It then creates a retained `OPEN_POOL` attempt, transitions it to `ACCEPTED`, and changes the same pool generation from `OPEN` to `CLAIMED`. The order remains `ASSIGNED`; no order-status history event, inventory, payment, cart, or availability mutation is performed. Duplicate and competing claims are rejected by locked state rechecks, with V5 generated active-assignment and pool constraints as final integrity protection. Persistence errors propagate and roll back the claim transaction. Unit tests do not establish MySQL lock or rollback behavior; those guarantees still require authorized isolated-MySQL concurrency verification.

Example decline request (reason is optional):

```http
POST /api/v1/delivery-partners/me/offers/803/decline
Content-Type: application/json
X-XSRF-TOKEN: <csrf-token>

{"reason":"Unable to reach the pickup point"}
```

Successful actions return the normal `ApiResponse` envelope with the updated offer status. Expected errors include `DELIVERY_OFFER_NOT_FOUND` (unknown or another partner's offer), `DELIVERY_OFFER_EXPIRED`, `DELIVERY_OFFER_NOT_ACTIONABLE`, `ORDER_NOT_DISPATCHABLE`, `DELIVERY_PARTNER_NOT_APPROVED`, `DELIVERY_PARTNER_UNAVAILABLE`, `DELIVERY_PARTNER_BUSY`, `INVALID_DECLINE_REASON`, `INVALID_ASSIGNMENT_ID`, and `INVALID_PAGINATION`. Real MySQL concurrency and transaction rollback are not established by mocked tests and require separately authorized isolated-database verification.
