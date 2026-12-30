package com.fooddelivery.service.recovery;

import com.fooddelivery.dto.common.PageResponse;
import com.fooddelivery.dto.recovery.RecoveryCaseEventResponse;
import com.fooddelivery.dto.recovery.RecoveryCaseResponse;
import com.fooddelivery.entity.*;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.*;
import com.fooddelivery.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RecoveryCaseLifecycleService {
    private static final String CUSTOMER="CUSTOMER", ADMIN="ADMIN";
    private static final Set<String> STATUSES=Set.of(RecoveryCase.AWAITING_CUSTOMER_REQUEST,
            RecoveryCase.REQUEST_SUBMITTED,RecoveryCase.UNDER_ADMIN_REVIEW,RecoveryCase.APPROVED,
            RecoveryCase.REJECTED,RecoveryCase.REOPENED_FOR_ADMIN_REVIEW);
    private final UserRepository users; private final OrderRepository orders; private final RecoveryCaseRepository cases;
    private final RecoveryCaseEventRepository events; private final RecoveryCaseEventService eventService;
    private final InAppNotificationService notificationService; private final Clock clock;

    public RecoveryCaseLifecycleService(UserRepository users, OrderRepository orders, RecoveryCaseRepository cases,
            RecoveryCaseEventRepository events, RecoveryCaseEventService eventService,
            InAppNotificationService notificationService, Clock clock) {
        this.users=users; this.orders=orders; this.cases=cases; this.events=events;
        this.eventService=eventService; this.notificationService=notificationService; this.clock=clock;
    }

    @Transactional
    public RecoveryCaseResponse submitCustomerRequest(Long orderId, AuthenticatedUser principal) {
        User actor=lockActor(principal,CUSTOMER);
        RecoveryCase observed=cases.findByOriginalOrder_IdAndOriginalOrder_Customer_Id(orderId,actor.getId())
                .orElseThrow(RecoveryCaseLifecycleService::caseNotFound);
        Order order=orders.findByIdAndCustomerIdForUpdate(orderId,actor.getId())
                .orElseThrow(RecoveryCaseLifecycleService::caseNotFound);
        RecoveryCase c=cases.findByIdAndOrderIdForUpdate(observed.getId(),orderId)
                .orElseThrow(RecoveryCaseLifecycleService::caseNotFound);
        ensureLinkedAndFailed(c,order);
        Instant instant=RecoveryTimestamp.normalize(clock.instant());
        LocalDateTime at=RecoveryTimestamp.utc(instant);
        if (!at.isBefore(c.getRequestDeadlineAt())) throw new ApiException(HttpStatus.CONFLICT,
                "RECOVERY_REQUEST_DEADLINE_EXPIRED","The recovery request deadline has passed");
        String previous=c.getStatus();
        try { c.submitCustomerRequest(at,at.plusMinutes(30)); }
        catch (IllegalStateException | IllegalArgumentException ex) { throw transitionConflict(); }
        cases.flush();
        eventService.record(c,"CUSTOMER_REQUEST_SUBMITTED",actor,CUSTOMER,null,
                Map.of("previousStatus",previous,"newStatus",c.getStatus(),"requestedAt",at.toString(),
                        "reviewTargetAt",c.getReviewTargetAt().toString()),at);
        // No ADMIN notification is created: the application has no approved ADMIN-recipient resolver.
        return response(c,at);
    }

    @Transactional(readOnly=true)
    public PageResponse<RecoveryCaseResponse> listAdminCases(String status,int page,int size,AuthenticatedUser principal) {
        requireCurrentActor(principal,ADMIN);
        validatePage(page,size); validateStatusFilter(status);
        Page<RecoveryCase> result=status==null
                ? cases.findAllByOrderByCreatedAtDescIdDesc(PageRequest.of(page,size))
                : cases.findAllByStatusOrderByCreatedAtDescIdDesc(status,PageRequest.of(page,size));
        LocalDateTime now=RecoveryTimestamp.utc(clock.instant());
        return PageResponse.from(result.map(c->response(c,now)));
    }

    @Transactional(readOnly=true)
    public RecoveryCaseResponse getAdminCase(Long caseId,AuthenticatedUser principal) {
        requireCurrentActor(principal,ADMIN); validateId(caseId);
        return response(cases.findById(caseId).orElseThrow(RecoveryCaseLifecycleService::caseNotFound),
                RecoveryTimestamp.utc(clock.instant()));
    }

    @Transactional(readOnly=true)
    public List<RecoveryCaseEventResponse> getAdminEvents(Long caseId,AuthenticatedUser principal) {
        requireCurrentActor(principal,ADMIN); validateId(caseId);
        if(!cases.existsById(caseId)) throw caseNotFound();
        return events.findAllByRecoveryCase_IdOrderByOccurredAtAscIdAsc(caseId).stream().map(e->
                new RecoveryCaseEventResponse(e.getId(),e.getEventType(),e.getActor()==null?null:e.getActor().getId(),
                        e.getActorRole(),e.getReason(),e.getMetadata(),e.getOccurredAt(),e.getCreatedAt())).toList();
    }

    @Transactional public RecoveryCaseResponse startReview(Long caseId,AuthenticatedUser principal) {
        return mutate(caseId,principal,(c,actor,at)->{String previous=c.getStatus(); c.startAdminReview(at);
            return new EventData("ADMIN_REVIEW_STARTED",null,previous,c.getStatus());});
    }
    @Transactional public RecoveryCaseResponse approve(Long caseId,String reason,AuthenticatedUser principal) {
        validateOptionalReason(reason);
        return mutate(caseId,principal,(c,actor,at)->{String previous=c.getStatus(); c.decide(true,cleanOptional(reason),at);
            return new EventData("ADMIN_CASE_APPROVED",cleanOptional(reason),previous,c.getStatus());});
    }
    @Transactional public RecoveryCaseResponse reject(Long caseId,String reason,AuthenticatedUser principal) {
        String required=requireWrittenReason(reason);
        return mutate(caseId,principal,(c,actor,at)->{String previous=c.getStatus(); c.decide(false,required,at);
            return new EventData("ADMIN_CASE_REJECTED",required,previous,c.getStatus());});
    }
    @Transactional public RecoveryCaseResponse reopen(Long caseId,String reason,AuthenticatedUser principal) {
        String required=requireWrittenReason(reason);
        return mutate(caseId,principal,(c,actor,at)->{String previous=c.getStatus(); c.reopen(required,at);
            return new EventData("ADMIN_CASE_REOPENED",required,previous,c.getStatus());});
    }

    private RecoveryCaseResponse mutate(Long caseId,AuthenticatedUser principal,Mutation mutation) {
        User actor=lockActor(principal,ADMIN); validateId(caseId);
        Long orderId=cases.findOriginalOrderIdById(caseId).orElseThrow(RecoveryCaseLifecycleService::caseNotFound);
        Order order=orders.findByIdForUpdate(orderId).orElseThrow(RecoveryCaseLifecycleService::caseNotFound);
        RecoveryCase c=cases.findByIdAndOrderIdForUpdate(caseId,orderId).orElseThrow(RecoveryCaseLifecycleService::caseNotFound);
        ensureLinkedAndFailed(c,order);
        LocalDateTime at=RecoveryTimestamp.utc(clock.instant());
        EventData event;
        try { event=mutation.apply(c,actor,at); }
        catch (IllegalArgumentException|IllegalStateException ex) { throw transitionConflict(); }
        cases.flush();
        RecoveryCaseEvent recordedEvent=eventService.record(c,event.type,actor,ADMIN,event.reason,
                Map.of("previousStatus",event.previousStatus,"newStatus",event.newStatus),at);
        String notificationBody="Recovery case " + c.getStatus().toLowerCase().replace('_',' ') + ".";
        notificationService.createRecoveryUpdate(c.getOriginalOrder().getCustomer(),recordedEvent,
                "RECOVERY_CASE_UPDATE","Recovery case updated",notificationBody,
                Map.of("recoveryCaseId",c.getId(),"status",c.getStatus()),at);
        return response(c,at);
    }

    private User lockActor(AuthenticatedUser p,String requiredRole) {
        if(p==null||p.getUserId()==null||p.getUserId()<=0) throw unauthenticated();
        User user=users.findByIdForUpdate(p.getUserId()).orElseThrow(RecoveryCaseLifecycleService::unauthenticated);
        validateRole(user,requiredRole); return user;
    }
    private void requireCurrentActor(AuthenticatedUser p,String role) {
        if(p==null||p.getUserId()==null||p.getUserId()<=0) throw unauthenticated();
        User user=users.findByIdWithRoles(p.getUserId()).orElseThrow(RecoveryCaseLifecycleService::unauthenticated);
        validateRole(user,role);
    }
    private static void validateRole(User user,String role) {
        if(user.getStatus()!=UserStatus.ACTIVE || user.getRoles().stream().map(Role::getName).noneMatch(role::equals))
            throw new ApiException(HttpStatus.FORBIDDEN,"ACCOUNT_OR_ROLE_INELIGIBLE","An active account with the required role is required");
    }
    private static void ensureLinkedAndFailed(RecoveryCase c,Order order) {
        if(!c.getOriginalOrder().getId().equals(order.getId()) || !c.getDeliveryFailure().getOrder().getId().equals(order.getId())) throw caseNotFound();
        if(!OrderStatus.DELIVERY_FAILED.name().equals(order.getStatus())) throw transitionConflict();
    }
    private static RecoveryCaseResponse response(RecoveryCase c,LocalDateTime now) { return RecoveryCaseQueryService.map(c,now); }
    private static void validatePage(int page,int size){if(page<0||size<1||size>50)throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_PAGINATION","Page must be nonnegative and size must be between 1 and 50");}
    private static void validateStatusFilter(String status){if(status!=null&&!STATUSES.contains(status))throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_RECOVERY_CASE_STATUS","Unsupported recovery case status");}
    private static void validateId(Long id){if(id==null||id<=0)throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_RECOVERY_CASE_ID","Recovery case ID must be positive");}
    private static String cleanOptional(String value){return value==null||value.isBlank()?null:value.trim();}
    private static void validateOptionalReason(String value){if(value!=null&&value.length()>2000)throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_RECOVERY_REASON","Reason must not exceed 2000 characters");}
    private static String requireWrittenReason(String value){if(value==null||value.isBlank()||value.length()>2000)throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_RECOVERY_REASON","A written reason of at most 2000 characters is required");return value.trim();}
    private static ApiException unauthenticated(){return new ApiException(HttpStatus.UNAUTHORIZED,"AUTHENTICATION_REQUIRED","Authentication is required");}
    private static ApiException caseNotFound(){return new ApiException(HttpStatus.NOT_FOUND,"RECOVERY_CASE_NOT_FOUND","Recovery case was not found");}
    private static ApiException transitionConflict(){return new ApiException(HttpStatus.CONFLICT,"RECOVERY_CASE_TRANSITION_NOT_ALLOWED","The recovery case cannot make that transition");}
    @FunctionalInterface private interface Mutation { EventData apply(RecoveryCase c,User actor,LocalDateTime at); }
    private record EventData(String type,String reason,String previousStatus,String newStatus) { }
}
