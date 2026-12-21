package com.finlog.transaction;

import com.finlog.user.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "transactions")
@Getter
@Setter
public class Transaction {

    @Id
    @UuidGenerator
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(nullable = false, length = 10)
    private String kind = "expense";

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 8)
    private String currency = "NGN";

    @Column(nullable = false, length = 50)
    private String category = "Other";

    /** {@code amount} expressed in the main currency, at the rate on the day it was logged. */
    @Column(name = "amount_home", nullable = false, precision = 14, scale = 2)
    private BigDecimal amountHome;

    /** 1 unit of {@code currency} = fxRate of the main currency. */
    @Column(name = "fx_rate", nullable = false, precision = 18, scale = 8)
    private BigDecimal fxRate = BigDecimal.ONE;

    /** {@code text} or {@code voice}: how the words were entered. */
    @Column(nullable = false, length = 10)
    private String via = "text";

    /** Set when the person changed the category after logging (a sign the AI got it wrong). */
    @Column(name = "category_changed_at")
    private Instant categoryChangedAt;

    private String merchant;

    private String note;

    @Column(name = "raw_text", nullable = false, columnDefinition = "text")
    private String rawText;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    void prePersist() {
        Instant now = Instant.now();
        if (occurredAt == null) {
            occurredAt = now;
        }
        createdAt = now;
        if (amountHome == null) {
            amountHome = amount;
        }
    }
}
