package com.languageapp.backend.entity;

import com.languageapp.backend.mail.*;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.Instant;
import java.util.UUID;

@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "mail_outbox", indexes = {
        @Index(name = "idx_mail_ready", columnList = "state,next_attempt_at,id"),
        @Index(name = "idx_mail_lease", columnList = "state,lease_until,id"),
        @Index(name = "idx_mail_retention", columnList = "completed_at,id"),
        @Index(name = "idx_mail_owner", columnList = "user_id,created_at,id")},
        uniqueConstraints = @UniqueConstraint(name = "uq_mail_intent", columnNames = "dedup_key"))
public class MailOutboxEntry {
    @Id
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private User owner;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private MailKind kind;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private MailState state;
    @Column(name = "dedup_key", nullable = false, length = 64)
    private String dedupKey;
    @Column(name = "key_id", nullable = false, length = 64)
    private String keyId;
    @Column(name = "encrypted_payload", columnDefinition = "bytea")
    private byte[] encryptedPayload;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;
    @Column(nullable = false)
    private int attempts;
    @Column(name = "lease_token")
    private UUID leaseToken;
    @Column(name = "lease_until")
    private Instant leaseUntil;
    @Column(name = "completed_at")
    private Instant completedAt;
    @Column(name = "last_failure", length = 32)
    private String lastFailure;
}
