package com.fooddelivery.service.recovery;

import com.fooddelivery.entity.AuditLog;
import com.fooddelivery.entity.RecoveryCase;
import com.fooddelivery.entity.RecoveryCaseEvent;
import com.fooddelivery.entity.User;
import com.fooddelivery.repository.AuditLogRepository;
import com.fooddelivery.repository.RecoveryCaseEventRepository;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Single write path for recovery events and their corresponding audit entries. */
@Service
public class RecoveryCaseEventService {
    private final RecoveryCaseEventRepository events;
    private final AuditLogRepository auditLogs;
    public RecoveryCaseEventService(RecoveryCaseEventRepository events, AuditLogRepository auditLogs) {
        this.events=Objects.requireNonNull(events); this.auditLogs=Objects.requireNonNull(auditLogs);
    }
    @Transactional
    public RecoveryCaseEvent record(RecoveryCase recoveryCase, String eventType, User actor, String actorRole,
            String reason, Map<String,Object> metadata, LocalDateTime at) {
        return record(recoveryCase, eventType, actor, actorRole, reason, metadata, at,
                "RECOVERY_CASE", recoveryCase.getId().toString());
    }

    @Transactional
    public RecoveryCaseEvent record(RecoveryCase recoveryCase, String eventType, User actor, String actorRole,
            String reason, Map<String,Object> metadata, LocalDateTime at, String auditEntityType,
            String auditEntityId) {
        RecoveryCaseEvent event=events.saveAndFlush(RecoveryCaseEvent.create(recoveryCase,eventType,actor,actorRole,reason,metadata,at));
        Map<String,Object> auditPayload=new LinkedHashMap<>();
        if(metadata!=null) auditPayload.putAll(metadata);
        auditPayload.put("actorRole",actorRole); auditPayload.put("eventId",event.getId()); auditPayload.put("eventType",eventType);
        if(reason!=null) auditPayload.put("reason",reason);
        auditLogs.saveAndFlush(AuditLog.create(actor,eventType,auditEntityType,auditEntityId,
                auditPayload,false,at));
        return event;
    }
}
