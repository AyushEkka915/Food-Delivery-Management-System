package com.fooddelivery.service.delivery;

import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryAssignmentStatus;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.repository.OrderRepository;
import com.fooddelivery.repository.UserRepository;
import java.util.Objects;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Revalidates an owned active assignment using the standard lifecycle lock order; writes no location data. */
@Service
@Profile("seedless-demo")
public class DeliverySimulationAssignmentGuard {
    private final UserRepository users;
    private final DeliveryAssignmentRepository assignments;
    private final OrderRepository orders;
    private final DeliveryPartnerRepository partners;

    public DeliverySimulationAssignmentGuard(UserRepository users, DeliveryAssignmentRepository assignments,
            OrderRepository orders, DeliveryPartnerRepository partners) {
        this.users = users; this.assignments = assignments; this.orders = orders; this.partners = partners;
    }

    @Transactional
    public void validate(long assignmentId, long userId, Long knownOrderId) {
        User user = users.findByIdForUpdate(userId).orElseThrow(DeliverySimulationAssignmentGuard::notFound);
        if (user.getStatus() != UserStatus.ACTIVE || user.getRoles().stream().map(Role::getName)
                .noneMatch("DELIVERY_PARTNER"::equals)) throw forbidden();
        long orderId = knownOrderId == null ? assignments.findOrderIdByIdAndPartnerUserId(assignmentId, userId)
                .orElseThrow(DeliverySimulationAssignmentGuard::notFound) : knownOrderId;
        Order order = orders.findByIdForUpdate(orderId).orElseThrow(DeliverySimulationAssignmentGuard::notFound);
        DeliveryPartner partner = partners.findByUserIdForUpdate(userId).orElseThrow(DeliverySimulationAssignmentGuard::notFound);
        if (!"APPROVED".equals(partner.getStatus())) throw forbidden();
        DeliveryAssignment assignment = assignments.findActiveByIdAndOrderIdAndPartnerIdForUpdate(
                assignmentId, orderId, partner.getId()).orElseThrow(DeliverySimulationAssignmentGuard::notFound);
        if (assignment.getOrder() == null || !Objects.equals(assignment.getOrder().getId(), order.getId())
                || (!DeliveryAssignmentStatus.ACCEPTED.name().equals(assignment.getStatus())
                    && !DeliveryAssignmentStatus.PICKED_UP.name().equals(assignment.getStatus()))
                || (!"ASSIGNED".equals(order.getStatus()) && !"PICKED_UP".equals(order.getStatus())
                    && !"OUT_FOR_DELIVERY".equals(order.getStatus()))) {
            throw new ApiException(HttpStatus.CONFLICT, "SIMULATION_ASSIGNMENT_NOT_ACCEPTED",
                    "Simulation requires an accepted active assignment");
        }
    }

    private static ApiException notFound() { return new ApiException(HttpStatus.NOT_FOUND, "DELIVERY_ASSIGNMENT_NOT_FOUND", "Delivery assignment was not found"); }
    private static ApiException forbidden() { return new ApiException(HttpStatus.FORBIDDEN, "ACTIVE_APPROVED_PARTNER_REQUIRED", "An active approved delivery partner is required"); }
}
