package com.fooddelivery.service.delivery;

import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryAssignmentSource;
import com.fooddelivery.entity.DeliveryAssignmentStatus;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.DeliveryAssignmentRepository.ExpiredManagerOfferTarget;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.repository.OrderRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Locks and revalidates one offer per transaction before applying its timeout transition. */
@Service
public class DeliveryOfferTimeoutWorker {
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Kolkata");

    private final OrderRepository orderRepository;
    private final DeliveryPartnerRepository partnerRepository;
    private final DeliveryAssignmentRepository assignmentRepository;
    private final Clock clock;

    public DeliveryOfferTimeoutWorker(OrderRepository orderRepository,
            DeliveryPartnerRepository partnerRepository,
            DeliveryAssignmentRepository assignmentRepository, Clock clock) {
        this.orderRepository = Objects.requireNonNull(orderRepository);
        this.partnerRepository = Objects.requireNonNull(partnerRepository);
        this.assignmentRepository = Objects.requireNonNull(assignmentRepository);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean timeOutIfStillEligible(ExpiredManagerOfferTarget target) {
        if (orderRepository.findByIdForUpdate(target.getOrderId()).isEmpty()) {
            return false;
        }
        DeliveryPartner partner = partnerRepository.findByIdForUpdate(target.getPartnerId()).orElse(null);
        if (partner == null) {
            return false;
        }
        DeliveryAssignment assignment = assignmentRepository.findByIdAndOrderIdAndPartnerIdForUpdate(
                target.getAssignmentId(), target.getOrderId(), partner.getId()).orElse(null);
        if (assignment == null
                || assignment.getAssignmentSource() != DeliveryAssignmentSource.MANAGER
                || !DeliveryAssignmentStatus.ASSIGNED.name().equals(assignment.getStatus())
                || assignment.getResponseDeadlineAt() == null) {
            return false;
        }

        LocalDateTime decisionAt = LocalDateTime.ofInstant(clock.instant(), MARKET_ZONE);
        if (decisionAt.isBefore(assignment.getResponseDeadlineAt())) {
            return false;
        }
        assignment.timeOut(decisionAt);
        assignmentRepository.flush();
        return true;
    }
}
