package com.fooddelivery.service.recovery;

import com.fooddelivery.dto.recovery.RecoveryCaseResponse;
import com.fooddelivery.entity.RecoveryCase;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.RecoveryCaseRepository;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RecoveryCaseQueryService {
    private final UserRepository users; private final RecoveryCaseRepository cases; private final Clock clock;
    public RecoveryCaseQueryService(UserRepository users, RecoveryCaseRepository cases, Clock clock) { this.users=users; this.cases=cases; this.clock=clock; }
    @Transactional(readOnly=true)
    public RecoveryCaseResponse getCustomerCase(Long orderId, AuthenticatedUser principal) {
        long userId=principalId(principal); User user=users.findByIdWithRoles(userId).orElseThrow(RecoveryCaseQueryService::unauthenticated);
        requireRoleAndActive(user,"CUSTOMER");
        RecoveryCase c=cases.findByOriginalOrder_IdAndOriginalOrder_Customer_Id(orderId,userId)
                .orElseThrow(RecoveryCaseQueryService::notFound);
        return map(c, RecoveryTimestamp.utc(Instant.now(clock)));
    }
    static RecoveryCaseResponse map(RecoveryCase c, java.time.LocalDateTime now) { var f=c.getDeliveryFailure();
        boolean reviewState=RecoveryCase.REQUEST_SUBMITTED.equals(c.getStatus())
                || RecoveryCase.UNDER_ADMIN_REVIEW.equals(c.getStatus())
                || RecoveryCase.REOPENED_FOR_ADMIN_REVIEW.equals(c.getStatus());
        boolean overdue=reviewState && c.getReviewTargetAt()!=null && !now.isBefore(c.getReviewTargetAt());
        return new RecoveryCaseResponse(
            c.getId(),c.getOriginalOrder().getId(),c.getStatus(),c.getRequestDeadlineAt(),c.getRequestedAt(),c.getReviewTargetAt(),
            f.getReason(),f.getClassification().name(),f.getFailedAt(),overdue); }
    private static long principalId(AuthenticatedUser p){if(p==null||p.getUserId()==null||p.getUserId()<=0)throw unauthenticated();return p.getUserId();}
    private static void requireRoleAndActive(User u,String role){if(u.getStatus()!=UserStatus.ACTIVE||u.getRoles().stream().map(Role::getName).noneMatch(role::equals))throw new ApiException(HttpStatus.FORBIDDEN,"ACCOUNT_OR_ROLE_INELIGIBLE","An active account with the required role is required");}
    private static ApiException unauthenticated(){return new ApiException(HttpStatus.UNAUTHORIZED,"AUTHENTICATION_REQUIRED","Authentication is required");}
    private static ApiException notFound(){return new ApiException(HttpStatus.NOT_FOUND,"RECOVERY_CASE_NOT_FOUND","Recovery case was not found");}
}
