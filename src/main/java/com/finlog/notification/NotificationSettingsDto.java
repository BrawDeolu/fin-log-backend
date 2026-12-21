package com.finlog.notification;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record NotificationSettingsDto(
        @NotNull @Valid Daily daily,
        @NotNull @Valid Budget budget,
        @NotNull @Valid Weekly weekly,
        @NotNull @Valid Coach coach,
        @NotNull @Valid Email email) {

    public record Daily(
            @NotNull Boolean on,
            @NotNull @Pattern(regexp = "([01]\\d|2[0-3]):[0-5]\\d", message = "must be a 24-hour time like 20:00")
                    String time) {
    }

    public record Budget(@NotNull Boolean on, @NotNull Integer at) {
    }

    public record Weekly(@NotNull Boolean on, @NotNull String day) {
    }

    public record Coach(@NotNull Boolean on) {
    }

    public record Email(@NotNull Boolean on) {
    }
}
