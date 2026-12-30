package com.finlog.notification;

import com.finlog.newsletter.NewsletterService;
import com.finlog.reminder.ReminderStore;
import com.finlog.user.User;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class NotificationSettingsService {

    static final List<Integer> BUDGET_LEVELS = List.of(50, 80, 90, 100);
    static final List<String> DAYS =
            List.of("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday");

    private final NotificationSettingsRepository repository;
    private final ReminderStore reminderStore;
    private final NewsletterService newsletterService;

    @Transactional(readOnly = true)
    public NotificationSettingsDto get(User user) {
        return repository.findById(user.getId()).map(this::toDto).orElseGet(() -> toDto(new NotificationSettings()));
    }

    @Transactional
    public NotificationSettingsDto save(User user, NotificationSettingsDto dto) {
        if (!BUDGET_LEVELS.contains(dto.budget().at())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Budget alerts can be set at 50, 80, 90 or 100 percent.");
        }
        if (!DAYS.contains(dto.weekly().day())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Pick a day of the week, like Sunday.");
        }
        NotificationSettings row = repository.findById(user.getId()).orElseGet(() -> {
            NotificationSettings fresh = new NotificationSettings();
            fresh.setUserId(user.getId());
            return fresh;
        });
        row.setDailyOn(dto.daily().on());
        row.setDailyTime(dto.daily().time());
        row.setBudgetOn(dto.budget().on());
        row.setBudgetAt(dto.budget().at());
        row.setWeeklyOn(dto.weekly().on());
        row.setWeeklyDay(dto.weekly().day());
        row.setCoachOn(dto.coach().on());
        if (row.isEmailOn() != dto.email().on()) {
            if (dto.email().on()) {
                row.setNewsletterConsentAt(Instant.now());
                row.setNewsletterSource("app");
            } else {
                row.setNewsletterOptedOutAt(Instant.now());
            }
            newsletterService.changedInApp(user, dto.email().on());
        }
        row.setEmailOn(dto.email().on());
        if (dto.reminderEmail() != null) {
            if (row.isReminderEmailOn() && !dto.reminderEmail().on()) {
                reminderStore.recordOptOut(user.getId(), "app");
            }
            row.setReminderEmailOn(dto.reminderEmail().on());
        }
        if (isTimezone(dto.timezone())) {
            row.setTimezone(dto.timezone());
        }
        return toDto(repository.save(row));
    }

    /** An unknown zone is ignored rather than failing the whole save. */
    private static boolean isTimezone(String name) {
        try {
            return name != null && name.length() <= 64 && ZoneId.of(name) != null;
        } catch (DateTimeException e) {
            return false;
        }
    }

    private NotificationSettingsDto toDto(NotificationSettings s) {
        return new NotificationSettingsDto(
                new NotificationSettingsDto.Daily(s.isDailyOn(), s.getDailyTime()),
                new NotificationSettingsDto.Budget(s.isBudgetOn(), s.getBudgetAt()),
                new NotificationSettingsDto.Weekly(s.isWeeklyOn(), s.getWeeklyDay()),
                new NotificationSettingsDto.Coach(s.isCoachOn()),
                new NotificationSettingsDto.Email(s.isEmailOn()),
                new NotificationSettingsDto.ReminderEmail(s.isReminderEmailOn()),
                s.getTimezone());
    }
}
