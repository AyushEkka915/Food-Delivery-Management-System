package com.fooddelivery.service.recovery;

import com.fooddelivery.dto.notification.InAppNotificationResponse;
import com.fooddelivery.entity.InAppNotification;
import com.fooddelivery.entity.RecoveryCaseEvent;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.InAppNotificationRepository;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InAppNotificationService {
    private final UserRepository users; private final InAppNotificationRepository notifications; private final Clock clock;
    public InAppNotificationService(UserRepository users, InAppNotificationRepository notifications, Clock clock) { this.users=users; this.notifications=notifications; this.clock=clock; }
    @Transactional(readOnly=true)
    public List<InAppNotificationResponse> list(AuthenticatedUser principal) {
        User user=activeUser(principal);
        return notifications.findTop100ByRecipient_IdOrderByCreatedAtDescIdDesc(user.getId()).stream().map(InAppNotificationService::map).toList();
    }
    @Transactional
    public InAppNotification createRecoveryUpdate(User recipient, RecoveryCaseEvent event, String type,
            String title, String body, Map<String,Object> payload, java.time.LocalDateTime at) {
        return notifications.saveAndFlush(InAppNotification.create(recipient,event,type,title,body,payload,at));
    }
    @Transactional
    public InAppNotificationResponse markRead(Long id, AuthenticatedUser principal) {
        User user=activeUser(principal);
        InAppNotification n=notifications.findByIdAndRecipientIdForUpdate(id,user.getId())
                .orElseThrow(InAppNotificationService::notFound);
        n.markRead(RecoveryTimestamp.utc(Instant.now(clock)));
        notifications.flush(); return map(n);
    }
    private User activeUser(AuthenticatedUser p) {
        if(p==null||p.getUserId()==null||p.getUserId()<=0)throw new ApiException(HttpStatus.UNAUTHORIZED,"AUTHENTICATION_REQUIRED","Authentication is required");
        User u=users.findByIdWithRoles(p.getUserId()).orElseThrow(()->new ApiException(HttpStatus.UNAUTHORIZED,"AUTHENTICATION_REQUIRED","Authentication is required"));
        if(u.getStatus()!=UserStatus.ACTIVE)throw new ApiException(HttpStatus.FORBIDDEN,"ACCOUNT_INACTIVE","An active account is required"); return u;
    }
    private static InAppNotificationResponse map(InAppNotification n){return new InAppNotificationResponse(n.getId(),n.getType(),n.getTitle(),n.getBody(),n.getStatus(),n.getCreatedAt(),n.getReadAt());}
    private static ApiException notFound(){return new ApiException(HttpStatus.NOT_FOUND,"NOTIFICATION_NOT_FOUND","Notification was not found");}
}
