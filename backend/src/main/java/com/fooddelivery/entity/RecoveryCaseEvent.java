package com.fooddelivery.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Objects;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "recovery_case_events")
public class RecoveryCaseEvent {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "recovery_case_id", nullable = false) private RecoveryCase recoveryCase;
    @Column(name = "event_type", nullable = false, length = 48) private String eventType;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "actor_user_id") private User actor;
    @Column(name = "actor_role", nullable = false, length = 32) private String actorRole;
    @Column(name = "reason", length = 2000) private String reason;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "metadata_json", columnDefinition = "JSON") private Map<String,Object> metadata;
    @Column(name = "occurred_at", nullable = false, updatable = false) private LocalDateTime occurredAt;
    @Column(name = "created_at", nullable = false, updatable = false) private LocalDateTime createdAt;
    protected RecoveryCaseEvent() { }
    public static RecoveryCaseEvent create(RecoveryCase c, String type, User actor, String role, String reason,
            Map<String,Object> metadata, LocalDateTime at) {
        Objects.requireNonNull(c); require(type, 48, "event type"); require(role, 32, "actor role"); Objects.requireNonNull(at);
        if (reason != null && reason.length() > 2000) throw new IllegalArgumentException("Event reason too long");
        RecoveryCaseEvent e = new RecoveryCaseEvent(); e.recoveryCase=c; e.eventType=type; e.actor=actor; e.actorRole=role;
        e.reason=reason; e.metadata=metadata == null ? null : Map.copyOf(metadata); e.occurredAt=at; e.createdAt=at; return e;
    }
    private static void require(String s,int n,String field){if(s==null||s.isBlank()||s.length()>n)throw new IllegalArgumentException("Invalid "+field);}
    public Long getId(){return id;} public RecoveryCase getRecoveryCase(){return recoveryCase;} public String getEventType(){return eventType;}
    public User getActor(){return actor;} public String getActorRole(){return actorRole;} public String getReason(){return reason;}
    public Map<String,Object> getMetadata(){return metadata;} public LocalDateTime getOccurredAt(){return occurredAt;} public LocalDateTime getCreatedAt(){return createdAt;}
}
