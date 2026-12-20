package com.languageapp.backend.entity;

import com.languageapp.backend.enums.AuthProvider;
import com.languageapp.backend.enums.DifficultyLevel;
import com.languageapp.backend.enums.Role;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.SQLDelete;
import org.hibernate.annotations.SQLRestriction;
import java.time.LocalDate;
import java.time.Instant;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "users")

//@SQLDelete(sql = "UPDATE users SET is_active = false WHERE user_id=?")
//@SQLRestriction("is_active = true")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "user_id", updatable = false, nullable = false)
    private UUID userId;

    /** Every ORM and bulk write participates; stale full-row saves must fail instead of losing another update. */
    @Version
    @Column(name = "row_version", nullable = false, columnDefinition = "bigint default 0")
    @com.fasterxml.jackson.annotation.JsonIgnore
    private long rowVersion;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false, unique = true)
    private String email;

    // nullable = true because we integrate oauth2 and by definition users with oauth2
    // do not have a password, hence we accommodate that solution into the db here
    @Column(name = "password_hash", nullable = true)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "auth_provider", nullable = false, length = 20)
    private AuthProvider authProvider = AuthProvider.LOCAL;

    @Column(name = "provider_id")
    private String providerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private Role role = Role.STUDENT;

    @Column(nullable = false)
    private Integer xp = 0;

    @Column(nullable = false)
    private Integer streak = 0;

    @Column(name = "is_verified", nullable = false)
    private boolean isVerified = false;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "last_login")
    private Instant lastLogin;

    @Column(name = "terms_accepted_at")
    private Instant termsAcceptedAt;

    @Column(name = "profile_picture_url", columnDefinition = "TEXT")
    private String profilePictureUrl;

//    @Column(name = "preferred_language", nullable = false, length = 10)
//    private String preferredLanguage = "en";
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "active_course_id", updatable = false)
    private Course activeCourse;

    // Only the compare-and-set repository operation may change selection metadata.
    // Other stale ORM updates (XP, profile, login) must never write these columns back.
    @Column(nullable = false, updatable = false, columnDefinition = "bigint default 0")
    private long activeCourseRevision;
    @Column(updatable = false)
    private UUID lastCourseIntentId;

    /**
     * User's preferred difficulty level for adaptive learning.
     * Enforced by Java Enum to guarantee type safety and prevent invalid values.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "preferred_difficulty", length = 20, nullable = false)
    private DifficultyLevel preferredDifficulty = DifficultyLevel.DYNAMIC;

    @Column(name = "user_tag", length = 4)
    private String userTag;

    @Column(name = "friend_code", unique = true, length = 10)
    private String friendCode;

    @Column(name = "hide_user_tag", nullable = false)
    private boolean hideUserTag;

    @Column(name = "hide_friend_code", nullable = false)
    private boolean hideFriendCode;

    /**
     * Budapest calendar date of the user's last valid learning activity.
     * Used by the scheduled Cron job to evaluate streak expirations.
     */
    @Column(name = "last_activity_date")
    private LocalDate lastActivityDate;

    @Column(name = "is_active", nullable = false)
    private boolean isActive = true;
}
