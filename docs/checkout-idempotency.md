# Checkout idempotency persistence

`checkout_idempotency` stores only successfully completed checkout results. The checkout service must persist the order, order items, COD payment, stock changes, cart deletion, and this idempotency row within one database transaction. It must not commit a standalone `PROCESSING` row.

The `(customer_id, idempotency_key)` unique constraint scopes keys to a customer and is the database backstop against duplicate records. The service should first lock the customer row, then look up the key and compare the stored request fingerprint. It creates the idempotency row only after the order exists, still inside the same transaction. If any later operation or commit fails, the transaction rolls back the idempotency row along with the order and the other checkout writes. A retry can then attempt checkout again.

The fingerprint is a lowercase SHA-256 hexadecimal digest of a canonical request representation. Do not include credentials, tokens, or address text. The checkout key is independent of `Payment.idempotency_key`.

## Checkout API

`POST /api/v1/orders/checkout` requires an authenticated customer and a nonblank `Idempotency-Key` header. The request body accepts only the ID of a saved delivery address:

```http
Authorization: Bearer <access-token>
Idempotency-Key: checkout-2026-06-10-unique-value
Content-Type: application/json
```

```json
{"addressId": 123}
```

The address must belong to the authenticated customer. COD is the only supported payment method; the server calculates monetary amounts using current database prices. A new successful checkout returns HTTP 201. Repeating the same key and request returns the original order with HTTP 200. Reusing a key for a different request returns HTTP 409 with `IDEMPOTENCY_KEY_REUSED`.

The response uses the standard `ApiResponse` envelope and the existing `OrderResponse` fields:

```json
{
  "success": true,
  "message": "Order placed successfully",
  "data": {
    "id": 501,
    "orderNumber": "order-number",
    "status": "PLACED",
    "addressSnapshot": {
      "label": "Home",
      "line1": "1 Example Street",
      "city": "Delhi",
      "pincode": "110001"
    },
    "items": [
      {
        "foodItemId": 31,
        "name": "Paneer",
        "unitPrice": 12.50,
        "quantity": 2,
        "lineTotal": 25.00,
        "notes": null
      }
    ],
    "subtotal": 25.00,
    "deliveryFee": 0.00,
    "tax": 0.00,
    "discount": 0.00,
    "total": 25.00,
    "paymentMethod": "COD",
    "paymentStatus": "PENDING",
    "placedAt": "2026-06-10T17:30:00"
  },
  "timestamp": "2026-06-10T12:00:00Z"
}
```

## Customer order history and details

`GET /api/v1/orders?page=0&size=10` returns the authenticated customer's orders, newest first (`placedAt` descending, then order ID descending). Page numbers start at zero; page size must be between 1 and 50. The response is wrapped in `ApiResponse` and includes the standard `PageResponse` metadata. The customer identity is taken from the authenticated principal, and the current database account must still be active.

`GET /api/v1/orders/{orderId}` returns one of that customer's orders. An unknown order and an order belonging to another customer both return `404 ORDER_NOT_FOUND`.

Both endpoints return the saved address and order-item snapshots. They do not reconstruct historical details from the current address, restaurant menu, or food-item records. Payment details are read from the COD payment associated with the order; missing or multiple COD payment records are treated as inconsistent server data.

Example history response (the `data` value is one paginated result):

```json
{
  "success": true,
  "message": "Orders retrieved successfully",
  "data": {
    "content": [
      {
        "id": 501,
        "orderNumber": "order-number",
        "status": "PLACED",
        "addressSnapshot": {
          "label": "Home",
          "line1": "1 Example Street",
          "line2": null,
          "city": "Delhi",
          "pincode": "110001",
          "latitude": null,
          "longitude": null,
          "locationId": null,
          "locationName": null
        },
        "items": [
          {
            "foodItemId": 31,
            "name": "Paneer",
            "unitPrice": 12.50,
            "quantity": 2,
            "lineTotal": 25.00,
            "notes": null
          }
        ],
        "subtotal": 25.00,
        "deliveryFee": 0.00,
        "tax": 0.00,
        "discount": 0.00,
        "total": 25.00,
        "paymentMethod": "COD",
        "paymentStatus": "PENDING",
        "placedAt": "2026-06-10T17:30:00"
      }
    ],
    "page": 0,
    "size": 10,
    "totalElements": 1,
    "totalPages": 1,
    "first": true,
    "last": true,
    "hasNext": false,
    "hasPrevious": false
  },
  "timestamp": "2026-06-10T12:00:00Z"
}
```
