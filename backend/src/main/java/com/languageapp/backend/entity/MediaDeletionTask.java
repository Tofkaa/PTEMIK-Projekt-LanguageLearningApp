package com.languageapp.backend.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;
import java.util.UUID;

/** Durable provider cleanup without account identity or credentials. Removed after provider acknowledgement. */
@Entity @Getter @Setter @NoArgsConstructor
@Table(name="media_deletion_tasks",indexes=@Index(name="idx_media_cleanup_due",columnList="next_attempt_at,lease_until"))
public class MediaDeletionTask {
    @Id @Column(length=255) private String publicId;
    @Column(nullable=false) private Instant createdAt;
    @Column(nullable=false) private Instant nextAttemptAt;
    @Column(nullable=false) private int attempts;
    private Instant leaseUntil;
    private UUID leaseToken;
}
