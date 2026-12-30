package com.finlog.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.finlog.newsletter.NewsletterService;
import com.finlog.reminder.ReminderStore;
import com.finlog.user.User;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class NotificationSettingsServiceTest {

    private final NotificationSettingsRepository repository = mock(NotificationSettingsRepository.class);
    private final ReminderStore reminders = mock(ReminderStore.class);
    private final NewsletterService newsletter = mock(NewsletterService.class);
    private final NotificationSettingsService service = new NotificationSettingsService(repository, reminders, newsletter);
    private final User user = new User();

    NotificationSettingsServiceTest() {
        user.setId(UUID.randomUUID());
        when(repository.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    private static NotificationSettingsDto dto(int at, String day) {
        return new NotificationSettingsDto(
                new NotificationSettingsDto.Daily(false, "07:30"),
                new NotificationSettingsDto.Budget(true, at),
                new NotificationSettingsDto.Weekly(true, day),
                new NotificationSettingsDto.Coach(false),
                new NotificationSettingsDto.Email(true),
                new NotificationSettingsDto.ReminderEmail(true),
                "Europe/London");
    }

    @Test
    void newUsersGetTheDefaults() {
        when(repository.findById(user.getId())).thenReturn(Optional.empty());

        var settings = service.get(user);

        assertThat(settings.daily()).isEqualTo(new NotificationSettingsDto.Daily(true, "20:00"));
        assertThat(settings.budget()).isEqualTo(new NotificationSettingsDto.Budget(true, 80));
        assertThat(settings.weekly()).isEqualTo(new NotificationSettingsDto.Weekly(true, "Sunday"));
        assertThat(settings.coach().on()).isTrue();
        assertThat(settings.email().on()).isFalse();
        assertThat(settings.reminderEmail().on()).isTrue();
        assertThat(settings.timezone()).isNull();
    }

    @Test
    void savedChoicesComeBack() {
        when(repository.findById(user.getId())).thenReturn(Optional.empty());

        var saved = service.save(user, dto(90, "Friday"));

        assertThat(saved).isEqualTo(dto(90, "Friday"));
    }

    @Test
    void budgetLevelMustBeOneOfTheAllowedOnes() {
        assertThatThrownBy(() -> service.save(user, dto(70, "Friday")))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
    }

    @Test
    void weekdayMustBeADayName() {
        assertThatThrownBy(() -> service.save(user, dto(80, "Someday")))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
    }
}
