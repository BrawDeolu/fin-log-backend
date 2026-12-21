package com.finlog.profile;

import com.finlog.user.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "profiles")
@Getter
@Setter
public class Profile {

    @Id
    @UuidGenerator
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    @Column(name = "display_name", length = 80)
    private String displayName;

    @Column(nullable = false, length = 8)
    private String currency = "NGN";

    @Column(name = "monthly_income", precision = 14, scale = 2)
    private BigDecimal monthlyIncome;

    @Column(name = "monthly_budget", precision = 14, scale = 2)
    private BigDecimal monthlyBudget;

    @Column(name = "savings_target", precision = 14, scale = 2)
    private BigDecimal savingsTarget;

    @Column(columnDefinition = "text")
    private String goals;

    /** Random name of the photo file; null when there is no photo. */
    @Column(name = "avatar_key", length = 64)
    private String avatarKey;

    @Column(nullable = false)
    private boolean onboarded = false;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "budget_items", columnDefinition = "jsonb", nullable = false)
    private List<BudgetItem> budgetItems = new ArrayList<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void prePersist() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = Instant.now();
    }
}
