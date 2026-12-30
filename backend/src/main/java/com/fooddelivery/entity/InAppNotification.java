package com.fooddelivery.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Objects;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "in_app_notifications", uniqueConstraints = @UniqueConstraint(
        name = "uk_in_app_notifications_event_recipient", columnNames = {"recovery_case_event_id", "recipient_user_id"}))
public class InAppNotification {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch=FetchType.LAZY, optional=false) @JoinColumn(name="recipient_user_id",nullable=false) private User recipient;
    @ManyToOne(fetch=FetchType.LAZY, optional=false) @JoinColumn(name="recovery_case_event_id",nullable=false) private RecoveryCaseEvent event;
    @Column(name="notification_type",nullable=false,length=48) private String type;
    @Column(name="title",nullable=false,length=120) private String title;
    @Column(name="body",nullable=false,length=1000) private String body;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name="payload_json",columnDefinition="JSON") private Map<String,Object> payload;
    @Column(name="status",nullable=false,length=16) private String status;
    @Column(name="read_at") private LocalDateTime readAt;
    @Column(name="created_at",nullable=false,updatable=false) private LocalDateTime createdAt;
    protected InAppNotification() { }
    public static InAppNotification create(User recipient, RecoveryCaseEvent event, String type, String title,
            String body, Map<String,Object> payload, LocalDateTime at) {
        Objects.requireNonNull(recipient); Objects.requireNonNull(event); Objects.requireNonNull(at);
        InAppNotification n=new InAppNotification(); n.recipient=recipient; n.event=event; n.type=bounded(type,48);
        n.title=bounded(title,120); n.body=bounded(body,1000); n.payload=payload==null?null:Map.copyOf(payload);
        n.status="UNREAD"; n.createdAt=at; return n;
    }
    public void markRead(LocalDateTime at){if("READ".equals(status))return; if(!"UNREAD".equals(status))throw new IllegalStateException("Unknown notification status"); status="READ"; readAt=Objects.requireNonNull(at);}
    private static String bounded(String s,int max){if(s==null||s.isBlank()||s.length()>max)throw new IllegalArgumentException("Invalid notification text");return s;}
    public Long getId(){return id;} public User getRecipient(){return recipient;} public RecoveryCaseEvent getEvent(){return event;}
    public String getType(){return type;} public String getTitle(){return title;} public String getBody(){return body;}
    public Map<String,Object> getPayload(){return payload;} public String getStatus(){return status;} public LocalDateTime getReadAt(){return readAt;} public LocalDateTime getCreatedAt(){return createdAt;}
}
