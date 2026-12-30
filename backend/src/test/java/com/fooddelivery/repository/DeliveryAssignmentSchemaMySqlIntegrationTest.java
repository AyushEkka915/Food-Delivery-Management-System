package com.fooddelivery.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryAssignmentStatus;
import com.fooddelivery.entity.DeliveryOrderPool;
import com.fooddelivery.entity.DeliveryOrderPoolStatus;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.User;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.Rollback;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.transaction.AfterTransaction;
import org.springframework.test.util.ReflectionTestUtils;

/** Exercises the V4/V5 delivery schema against real MySQL under the isolated test-profile guard. */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Rollback
class DeliveryAssignmentSchemaMySqlIntegrationTest {
    private static final LocalDateTime AT = LocalDateTime.of(2026, 7, 1, 12, 0);

    @Autowired private JdbcTemplate jdbc;
    @Autowired private TestEntityManager entityManager;
    @Autowired private DeliveryAssignmentRepository assignmentRepository;
    @Autowired private DeliveryOrderPoolRepository poolRepository;
    @Autowired private DeliveryPartnerRepository partnerRepository;

    private Fixture fixture;

    @BeforeEach
    void createUniqueFixture() {
        String key = "v748" + UUID.randomUUID().toString().replace("-", "");
        fixture = new Fixture(key, null, null, null, null);
        Long ownerId = insertUser(key + "-owner");
        Long partnerUser1 = insertUser(key + "-partner-a");
        Long partnerUser2 = insertUser(key + "-partner-b");
        String ownerPhone = phone();
        jdbc.update("""
                INSERT INTO restaurants (owner_user_id, name, phone, address_line, city, cuisine, status)
                VALUES (?, ?, ?, 'Test Road', 'Test City', 'Test', 'APPROVED')
                """, ownerId, key, ownerPhone);
        Long restaurantId = jdbc.queryForObject("SELECT id FROM restaurants WHERE owner_user_id = ?", Long.class,
                ownerId);
        String orderPrefix = key.substring(key.length() - 12);
        Long order1 = insertOrder(orderPrefix + "-order-a", ownerId, restaurantId);
        Long order2 = insertOrder(orderPrefix + "-order-b", ownerId, restaurantId);
        Long partner1 = insertPartner(partnerUser1, "bike-a-" + key.substring(4, 14));
        Long partner2 = insertPartner(partnerUser2, "bike-b-" + key.substring(4, 14));
        fixture = new Fixture(key, order1, order2, partner1, partner2);
    }

    @AfterTransaction
    void verifyFixtureWasRolledBack() {
        Integer remaining = jdbc.queryForObject(
                "SELECT COUNT(*) FROM users WHERE email LIKE ?", Integer.class, fixture.key() + "%");
        assertEquals(0, remaining, "all fixture users must be absent after the test transaction rolls back");
    }

    @Test
    void assignmentAttemptsPersistInDeterministicOrderAndAllowLegacyNullMetadata() {
        insertAssignment(fixture.order1(), fixture.partner1(), "DECLINED", 2, null, null, null);
        insertAssignment(fixture.order1(), fixture.partner1(), "TIMED_OUT", 1, null, null, null);

        List<DeliveryAssignment> attempts = assignmentRepository
                .findAllByOrder_IdOrderByAttemptNoAscIdAsc(fixture.order1());

        assertEquals(List.of(1, 2), attempts.stream().map(DeliveryAssignment::getAttemptNo).toList());
        assertEquals(List.of("TIMED_OUT", "DECLINED"), attempts.stream().map(DeliveryAssignment::getStatus).toList());
        assertNull(attempts.getFirst().getAssignmentSource());
        assertNull(attempts.getFirst().getResponseDeadlineAt());
        assertNull(attempts.getFirst().getDeclineReason());
    }

    @Test
    void mysqlRejectsDuplicateOrderAttemptNumber() {
        insertAssignment(fixture.order1(), fixture.partner1(), "DECLINED", 1, null, null, null);

        assertThrows(DataIntegrityViolationException.class,
                () -> insertAssignment(fixture.order1(), fixture.partner2(), "DECLINED", 1, null, null, null));
    }

    @ParameterizedTest
    @EnumSource(value = DeliveryAssignmentStatus.class, names = {"ASSIGNED", "ACCEPTED", "PICKED_UP"})
    void eachActiveStatusOccupiesTheGeneratedActiveOrderKey(DeliveryAssignmentStatus status) {
        insertAssignment(fixture.order1(), fixture.partner1(), status.name(), 1, "MANAGER", null, null);

        assertThrows(DataIntegrityViolationException.class,
                () -> insertAssignment(fixture.order1(), fixture.partner2(), status.name(), 2,
                        "MANAGER", null, null));
    }

    @ParameterizedTest
    @EnumSource(value = DeliveryAssignmentStatus.class, names = {"ASSIGNED", "ACCEPTED", "PICKED_UP"})
    void eachActiveStatusOccupiesTheGeneratedActivePartnerKey(DeliveryAssignmentStatus status) {
        insertAssignment(fixture.order1(), fixture.partner1(), status.name(), 1, "MANAGER", null, null);

        assertThrows(DataIntegrityViolationException.class,
                () -> insertAssignment(fixture.order2(), fixture.partner1(), status.name(), 1,
                        "MANAGER", null, null));
    }

    @Test
    void nonActiveStatusesDoNotOccupyEitherGeneratedActiveKey() {
        List<String> inactive = List.of("DECLINED", "TIMED_OUT", "COMPLETED", "CANCELLED", "DELIVERY_FAILED");
        for (int index = 0; index < inactive.size(); index++) {
            insertAssignment(fixture.order1(), fixture.partner1(), inactive.get(index), index + 1, null, null, null);
        }

        List<DeliveryAssignment> rows = assignmentRepository
                .findAllByOrder_IdOrderByAttemptNoAscIdAsc(fixture.order1());
        assertEquals(inactive, rows.stream().map(DeliveryAssignment::getStatus).toList());
        Integer occupiedActiveKeys = jdbc.queryForObject("""
                SELECT COUNT(*) FROM delivery_assignments WHERE order_id = ?
                  AND (active_order_id IS NOT NULL OR active_partner_id IS NOT NULL)
                """, Integer.class, fixture.order1());
        assertEquals(0, occupiedActiveKeys);
    }

    @Test
    void openPoolReleasePersistsReleaseExpiryAndRadiusAndRejectsSecondOpenRelease() {
        DeliveryOrderPool pool = DeliveryOrderPool.release(
                entityManager.getEntityManager().getReference(Order.class, fixture.order1()), 1,
                AT, AT.plusMinutes(30), new BigDecimal("3.00"), new BigDecimal("22.572600"),
                new BigDecimal("88.363900"));
        entityManager.persistAndFlush(pool);
        entityManager.clear();

        DeliveryOrderPool open = poolRepository.findOpenByOrderId(fixture.order1()).orElseThrow();
        assertEquals(1, open.getReleaseNo());
        assertEquals(AT, open.getReleasedAt());
        assertEquals(AT.plusMinutes(30), open.getExpiresAt());
        assertEquals(new BigDecimal("3.00"), open.getRadiusKm());

        assertThrows(DataIntegrityViolationException.class,
                () -> insertPool(fixture.order1(), 2, "OPEN", null));
    }

    @Test
    void claimedPoolDoesNotOccupyTheGeneratedOpenOrderKeyAndRetainsClaimReference() {
        Long assignmentId = insertAssignment(fixture.order1(), fixture.partner1(), "ACCEPTED", 1,
                "OPEN_POOL", AT.plusMinutes(1), null);
        insertPool(fixture.order1(), 1, "CLAIMED", assignmentId);
        insertPool(fixture.order1(), 2, "OPEN", null);

        DeliveryOrderPool claimed = poolRepository
                .findAllByOrder_IdAndStatusOrderByReleaseNoAscIdAsc(
                        fixture.order1(), DeliveryOrderPoolStatus.CLAIMED)
                .getFirst();
        DeliveryOrderPool open = poolRepository.findOpenByOrderId(fixture.order1()).orElseThrow();
        assertEquals(assignmentId, claimed.getClaimedAssignment().getId());
        assertNotNull(claimed.getClaimedAt());
        assertEquals(2, open.getReleaseNo());
    }

    @Test
    void compositeForeignKeyRejectsPoolClaimForAssignmentFromAnotherOrder() {
        Long assignmentId = insertAssignment(fixture.order1(), fixture.partner1(), "ACCEPTED", 1,
                "OPEN_POOL", AT.plusMinutes(1), null);

        assertThrows(DataIntegrityViolationException.class,
                () -> insertPool(fixture.order2(), 1, "CLAIMED", assignmentId));
    }

    @Test
    void deliveryPartnerLocationTimestampPersistsAsNullableDatetime6() {
        Long userId = insertUser(fixture.key() + "-timestamp-partner");
        DeliveryPartner created = DeliveryPartner.create(
                entityManager.getEntityManager().getReference(User.class, userId), "BIKE",
                "bike-ts-" + fixture.key().substring(4, 14));
        ReflectionTestUtils.setField(created, "locationUpdatedAt", null);
        DeliveryPartner saved = partnerRepository.saveAndFlush(created);
        Long partnerId = saved.getId();
        entityManager.clear();

        DeliveryPartner persisted = partnerRepository.findById(partnerId).orElseThrow();
        assertNull(persisted.getLocationUpdatedAt());

        LocalDateTime timestamp = LocalDateTime.of(2026, 7, 1, 12, 34, 56, 123456000);
        ReflectionTestUtils.setField(persisted, "locationUpdatedAt", timestamp);
        partnerRepository.saveAndFlush(persisted);
        entityManager.clear();

        DeliveryPartner reread = partnerRepository.findById(partnerId).orElseThrow();
        assertEquals(timestamp, reread.getLocationUpdatedAt());
        assertEquals("BIKE", reread.getVehicleType());
        assertEquals("PENDING", reread.getStatus());
    }

    private Long insertUser(String suffix) {
        String email = fixtureEmailSafe(suffix);
        jdbc.update("""
                INSERT INTO users (name, email, phone, password_hash, status)
                VALUES ('Schema Test', ?, ?, 'integration-test-placeholder', 'ACTIVE')
                """, email, phone());
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private Long insertOrder(String number, Long customerId, Long restaurantId) {
        jdbc.update("""
                INSERT INTO orders (order_number, customer_id, restaurant_id, address_snapshot,
                                    status, subtotal, total, payment_method)
                VALUES (?, ?, ?, JSON_OBJECT(), 'READY_FOR_PICKUP', 0.00, 0.00, 'COD')
                """, number, customerId, restaurantId);
        return jdbc.queryForObject("SELECT id FROM orders WHERE order_number = ?", Long.class, number);
    }

    private Long insertPartner(Long userId, String vehicleNumber) {
        jdbc.update("""
                INSERT INTO delivery_partners (user_id, vehicle_type, vehicle_number)
                VALUES (?, 'BIKE', ?)
                """, userId, vehicleNumber);
        return jdbc.queryForObject("SELECT id FROM delivery_partners WHERE user_id = ?", Long.class, userId);
    }

    private Long insertAssignment(Long orderId, Long partnerId, String status, int attemptNo,
            String source, LocalDateTime acceptedAt, String reason) {
        jdbc.update("""
                INSERT INTO delivery_assignments
                    (order_id, partner_id, status, attempt_no, assignment_source, assigned_at,
                     accepted_at, decline_reason)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, orderId, partnerId, status, attemptNo, source, AT, acceptedAt, reason);
        return jdbc.queryForObject("""
                SELECT id FROM delivery_assignments WHERE order_id = ? AND attempt_no = ?
                """, Long.class, orderId, attemptNo);
    }

    private void insertPool(Long orderId, int releaseNo, String status, Long assignmentId) {
        jdbc.update("""
                INSERT INTO delivery_order_pool
                    (order_id, release_no, status, released_at, expires_at, radius_km,
                     restaurant_latitude, restaurant_longitude, claimed_at, claimed_assignment_id)
                VALUES (?, ?, ?, ?, ?, 3.00, 22.572600, 88.363900, ?, ?)
                """, orderId, releaseNo, status, AT, AT.plusMinutes(30),
                assignmentId == null ? null : AT.plusMinutes(2), assignmentId);
    }

    private String fixtureEmailSafe(String suffix) {
        return fixture.key() + "-" + suffix.substring(suffix.lastIndexOf('-') + 1) + "@example.test";
    }

    private static String phone() {
        return "+91" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    private record Fixture(String key, Long order1, Long order2, Long partner1, Long partner2) { }
}
