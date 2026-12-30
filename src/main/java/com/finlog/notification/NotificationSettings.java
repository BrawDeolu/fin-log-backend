package com.finlog.notification;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

/** One row per user. The id is the user's id; a user without a row has the defaults. */
@Entity
@Table(name = "notification_settings")
@Getter
@Setter
public class NotificationSettings {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "daily_on", nullable = false)
    private boolean dailyOn = true;

    @Column(name = "daily_time", nullable = false, length = 5)
    private String dailyTime = "20:00";

    @Column(name = "budget_on", nullable = false)
    private boolean budgetOn = true;

    @Column(name = "budget_at", nullable = false)
    private int budgetAt = 80;

    @Column(name = "weekly_on", nullable = false)
    private boolean weeklyOn = true;

    @Column(name = "weekly_day", nullable = false, length = 10)
    private String weeklyDay = "Sunday";

    @Column(name = "coach_on", nullable = false)
    private boolean coachOn = true;

    /** The FinLog newsletter, which people must opt in to. */
    @Column(name = "email_on", nullable = false)
    private boolean emailOn = false;

    /** When they last turned the newsletter on, kept after they turn it off as proof of consent. */
    @Column(name = "newsletter_consent_at")
    private Instant newsletterConsentAt;

    @Column(name = "newsletter_opted_out_at")
    private Instant newsletterOptedOutAt;

    /** Where they agreed: {@code app}. */
    @Column(name = "newsletter_source", length = 20)
    private String newsletterSource;

    /** Opt-out, unlike the newsletter: these emails are about the user's own logging. */
    @Column(name = "reminder_email_on", nullable = false)
    private boolean reminderEmailOn = true;

    /** IANA name; null until the app sends it. */
    @Column(length = 64)
    private String timezone;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }
}
