package com.fooddelivery.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.math.BigDecimal;
import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DeliveryAssignmentTest {
    private static final LocalDateTime ASSIGNED_AT = LocalDateTime.of(2026, 10, 31, 12, 0);

    @Test
    void createsAssignmentForReadyOrderWithExplicitTimestamp() {
        DeliveryAssignment assignment = DeliveryAssignment.create(readyOrder(), partner(), ASSIGNED_AT);

        assertEquals("ASSIGNED", assignment.getStatus());
        assertEquals(ASSIGNED_AT, assignment.getAssignedAt());
    }

    @Test
    void rejectsInvalidAssignmentDataAndOrderState() {
        assertThrows(NullPointerException.class, () -> DeliveryAssignment.create(null, partner(), ASSIGNED_AT));
        assertThrows(NullPointerException.class, () -> DeliveryAssignment.create(readyOrder(), null, ASSIGNED_AT));
        assertThrows(IllegalArgumentException.class, () -> DeliveryAssignment.create(readyOrder(), partner(), null));
        assertThrows(IllegalStateException.class,
                () -> DeliveryAssignment.create(placedOrder(), partner(), ASSIGNED_AT));
    }

    @Test
    void acceptsOnlyAssignedStateAndRecordsAcceptanceTime() {
        DeliveryAssignment assignment = assignment();
        LocalDateTime acceptedAt = ASSIGNED_AT.plusMinutes(1);

        assignment.accept(acceptedAt);

        assertEquals("ACCEPTED", assignment.getStatus());
        assertEquals(acceptedAt, assignment.getAcceptedAt());
        assertThrows(IllegalStateException.class, () -> assignment.accept(acceptedAt.plusMinutes(1)));
    }

    @Test
    void declinedAssignmentCannotBeAcceptedOrPickedUp() {
        DeliveryAssignment assignment = assignment();
        LocalDateTime declinedAt = ASSIGNED_AT.plusMinutes(1);

        assignment.decline(declinedAt);

        assertEquals("DECLINED", assignment.getStatus());
        assertEquals(declinedAt, assignment.getDeclinedAt());
        assertThrows(IllegalStateException.class, () -> assignment.accept(declinedAt.plusMinutes(1)));
        assertThrows(IllegalStateException.class, () -> assignment.markPickedUp(declinedAt.plusMinutes(1)));
    }

    @Test
    void acceptedAssignmentCannotBeDeclinedBeforePickup() {
        DeliveryAssignment assignment = assignment();
        LocalDateTime acceptedAt = ASSIGNED_AT.plusMinutes(1);
        LocalDateTime declinedAt = ASSIGNED_AT.plusMinutes(2);
        assignment.accept(acceptedAt);

        assertThrows(IllegalStateException.class, () -> assignment.decline(declinedAt));
        assertEquals("ACCEPTED", assignment.getStatus());
        assertEquals(acceptedAt, assignment.getAcceptedAt());
        assertNull(assignment.getDeclinedAt());
    }

    @Test
    void pickupRequiresAcceptanceAndCompletionRequiresPickup() {
        DeliveryAssignment assignment = assignment();
        assertThrows(IllegalStateException.class, () -> assignment.markPickedUp(ASSIGNED_AT.plusMinutes(1)));

        LocalDateTime acceptedAt = ASSIGNED_AT.plusMinutes(1);
        LocalDateTime pickedUpAt = ASSIGNED_AT.plusMinutes(2);
        LocalDateTime completedAt = ASSIGNED_AT.plusMinutes(3);
        assignment.accept(acceptedAt);
        assignment.markPickedUp(pickedUpAt);
        assertEquals("PICKED_UP", assignment.getStatus());
        assertEquals(pickedUpAt, assignment.getPickedUpAt());
        assertThrows(IllegalStateException.class, () -> assignment.decline(pickedUpAt.plusNanos(1)));
        assertThrows(IllegalArgumentException.class,
                () -> assignment.complete(pickedUpAt.minusNanos(1)));

        assignment.complete(completedAt);

        assertEquals("COMPLETED", assignment.getStatus());
        assertEquals(completedAt, assignment.getDeliveredAt());
        assertThrows(IllegalStateException.class, () -> assignment.complete(completedAt.plusMinutes(1)));
    }

    @Test
    void rejectsNullOrChronologicallyInvalidActionTimestamps() {
        DeliveryAssignment assignment = assignment();
        assertThrows(IllegalArgumentException.class, () -> assignment.accept(null));
        assertThrows(IllegalArgumentException.class, () -> assignment.accept(ASSIGNED_AT.minusNanos(1)));

        assignment.accept(ASSIGNED_AT.plusMinutes(1));
        assertThrows(IllegalArgumentException.class, () -> assignment.markPickedUp(ASSIGNED_AT));
    }

    @Test
    void newAttemptsValidateSourceSequenceAndManagerDeadline() {
        DeliveryAssignment initial = DeliveryAssignment.createAttempt(readyOrder(), partner(), 1,
                DeliveryAssignmentSource.MANAGER, ASSIGNED_AT, ASSIGNED_AT.plusSeconds(120));
        assertEquals(1, initial.getAttemptNo());
        assertEquals(DeliveryAssignmentSource.MANAGER, initial.getAssignmentSource());
        assertEquals(ASSIGNED_AT.plusSeconds(120), initial.getResponseDeadlineAt());

        Order alreadyAssigned = readyOrder();
        alreadyAssigned.assignDelivery(ASSIGNED_AT);
        DeliveryAssignment poolAttempt = DeliveryAssignment.createAttempt(alreadyAssigned, partner(), 2,
                DeliveryAssignmentSource.OPEN_POOL, ASSIGNED_AT.plusMinutes(1), null);
        assertEquals(2, poolAttempt.getAttemptNo());
        assertEquals(DeliveryAssignmentSource.OPEN_POOL, poolAttempt.getAssignmentSource());
        assertEquals(null, poolAttempt.getResponseDeadlineAt());

        assertThrows(IllegalArgumentException.class, () -> DeliveryAssignment.createAttempt(
                readyOrder(), partner(), 0, DeliveryAssignmentSource.MANAGER, ASSIGNED_AT,
                ASSIGNED_AT.plusSeconds(120)));
        assertThrows(IllegalArgumentException.class, () -> DeliveryAssignment.createAttempt(
                readyOrder(), partner(), 1, DeliveryAssignmentSource.MANAGER, ASSIGNED_AT, ASSIGNED_AT));
        assertThrows(IllegalArgumentException.class, () -> DeliveryAssignment.createAttempt(
                alreadyAssigned, partner(), 2, DeliveryAssignmentSource.OPEN_POOL, ASSIGNED_AT, ASSIGNED_AT));
    }

    @Test
    void managerOfferCannotBeAcceptedAtOrAfterItsResponseDeadline() {
        LocalDateTime deadline = ASSIGNED_AT.plusSeconds(120);
        DeliveryAssignment assignment = DeliveryAssignment.createAttempt(readyOrder(), partner(), 1,
                DeliveryAssignmentSource.MANAGER, ASSIGNED_AT, deadline);

        assertThrows(IllegalStateException.class, () -> assignment.accept(deadline.plusNanos(1)));
        assertThrows(IllegalStateException.class, () -> assignment.accept(deadline));

        DeliveryAssignment beforeDeadline = DeliveryAssignment.createAttempt(readyOrder(), partner(), 1,
                DeliveryAssignmentSource.MANAGER, ASSIGNED_AT, deadline);
        beforeDeadline.accept(deadline.minusNanos(1));
        assertEquals("ACCEPTED", beforeDeadline.getStatus());
    }

    @Test
    void cancellationFromAssignedRetainsAttemptAsTerminalHistory() {
        DeliveryAssignment assignment = assignment();
        assignment.cancel();
        assertEquals("CANCELLED", assignment.getStatus());
        assertThrows(IllegalStateException.class, assignment::cancel);
    }

    @Test
    void cancellationFromAcceptedIsAllowedAndPreservesAcceptanceMetadata() {
        DeliveryAssignment assignment = assignment();
        LocalDateTime acceptedAt = ASSIGNED_AT.plusMinutes(1);
        assignment.accept(acceptedAt);

        assignment.cancel();

        assertEquals("CANCELLED", assignment.getStatus());
        assertEquals(acceptedAt, assignment.getAcceptedAt());
    }

    @Test
    void cancellationAfterPickupAndCompletionIsRejectedWithoutMutation() {
        DeliveryAssignment pickedUp = assignment();
        pickedUp.accept(ASSIGNED_AT.plusMinutes(1));
        pickedUp.markPickedUp(ASSIGNED_AT.plusMinutes(2));
        assertCancellationRejectedWithoutMutation(pickedUp, "PICKED_UP");

        DeliveryAssignment completed = assignment();
        completed.accept(ASSIGNED_AT.plusMinutes(1));
        completed.markPickedUp(ASSIGNED_AT.plusMinutes(2));
        completed.complete(ASSIGNED_AT.plusMinutes(3));
        assertCancellationRejectedWithoutMutation(completed, "COMPLETED");
    }

    @Test
    void cancellationFromDeclinedTimedOutCancelledAndDeliveryFailedIsRejectedWithoutMutation()
            throws ReflectiveOperationException {
        DeliveryAssignment declined = assignment();
        declined.decline(ASSIGNED_AT.plusMinutes(1));
        assertCancellationRejectedWithoutMutation(declined, "DECLINED");

        for (DeliveryAssignmentStatus status : new DeliveryAssignmentStatus[]{
                DeliveryAssignmentStatus.TIMED_OUT,
                DeliveryAssignmentStatus.CANCELLED,
                DeliveryAssignmentStatus.DELIVERY_FAILED
        }) {
            DeliveryAssignment assignment = assignment();
            setStatus(assignment, status);
            assertCancellationRejectedWithoutMutation(assignment, status.name());
        }
    }

    @Test
    void activeClassificationMatchesDatabaseGeneratedKeyStates() {
        assertTrue(DeliveryAssignmentStatus.ASSIGNED.isActive());
        assertTrue(DeliveryAssignmentStatus.ACCEPTED.isActive());
        assertTrue(DeliveryAssignmentStatus.PICKED_UP.isActive());
        for (DeliveryAssignmentStatus status : DeliveryAssignmentStatus.values()) {
            if (status != DeliveryAssignmentStatus.ASSIGNED && status != DeliveryAssignmentStatus.ACCEPTED
                    && status != DeliveryAssignmentStatus.PICKED_UP) {
                assertEquals(false, status.isActive(), status.name());
            }
        }
        assertEquals(8, DeliveryAssignmentStatus.values().length);
    }

    private static DeliveryAssignment assignment() {
        return DeliveryAssignment.create(readyOrder(), partner(), ASSIGNED_AT);
    }

    private static void assertCancellationRejectedWithoutMutation(DeliveryAssignment assignment,
            String expectedStatus) {
        assertEquals(expectedStatus, assignment.getStatus());
        assertThrows(IllegalStateException.class, assignment::cancel);
        assertEquals(expectedStatus, assignment.getStatus());
    }

    private static void setStatus(DeliveryAssignment assignment, DeliveryAssignmentStatus status)
            throws ReflectiveOperationException {
        Field statusField = DeliveryAssignment.class.getDeclaredField("status");
        statusField.setAccessible(true);
        statusField.set(assignment, status.name());
    }

    private static DeliveryPartner partner() {
        return DeliveryPartner.create(mock(User.class), "BICYCLE", "WB00AA0000");
    }

    private static Order readyOrder() {
        Order order = placedOrder();
        order.confirm(ASSIGNED_AT.minusMinutes(3));
        order.startPreparation(ASSIGNED_AT.minusMinutes(2));
        order.markReadyForPickup(ASSIGNED_AT.minusMinutes(1));
        return order;
    }

    private static Order placedOrder() {
        return Order.create("ASGN-ORDER-000000000001", mock(User.class), mock(Restaurant.class), null,
                Map.of("line1", "Test Road"), null, new BigDecimal("10.00"), new BigDecimal("10.00"), "COD");
    }
}
