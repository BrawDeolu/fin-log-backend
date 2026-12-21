package com.finlog.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "users")
@Getter
@Setter
public class User {

    @Id
    @UuidGenerator
    private UUID id;

    @Column(nullable = false, unique = true)
    private String email;

    /** Null for accounts created through Google sign-in that never set a password. */
    @Column(name = "password_hash")
    private String passwordHash;

    /** Google account {@code sub}; set once the user has signed in with Google. */
    @Column(name = "google_id", unique = true)
    private String googleId;

    /** False until an email/password sign-up confirms its address (when confirmation is required). */
    @Column(name = "email_verified", nullable = false)
    private boolean emailVerified;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** {@code user}, {@code viewer} or {@code admin}. */
    @Column(nullable = false, length = 10)
    private String role = "user";

    @Column(name = "role_updated_at")
    private Instant roleUpdatedAt;

    @Column(nullable = false)
    private boolean disabled;

    @Column(name = "disabled_reason", length = 300)
    private String disabledReason;

    @Column(name = "last_sign_in_at")
    private Instant lastSignInAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}
