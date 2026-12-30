package com.finlog.reminder;

import com.finlog.transaction.PeriodTotals;
import com.finlog.user.User;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Days marked "Nothing spent today", so the streak is the same on every device. */
@RestController
@RequestMapping("/streak/no-spend")
@RequiredArgsConstructor
public class NoSpendController {

    private static final int DAYS_BACK = 400;

    public record NoSpendDays(List<LocalDate> dates) {
    }

    private final JdbcClient jdbc;

    @GetMapping
    public NoSpendDays list(@AuthenticationPrincipal User user) {
        return new NoSpendDays(jdbc.sql("select day from no_spend_days where user_id = :user and day > :after order by day")
                .param("user", user.getId())
                .param("after", LocalDate.now(PeriodTotals.ZONE).minusDays(DAYS_BACK))
                .query(LocalDate.class)
                .list());
    }

    @PutMapping("/{day}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void mark(
            @AuthenticationPrincipal User user, @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day) {
        // The person's clock can be a day ahead of ours.
        if (day.getYear() < 1970 || day.isAfter(LocalDate.now(PeriodTotals.ZONE).plusDays(1))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That day hasn't happened yet, or is too long ago.");
        }
        jdbc.sql("insert into no_spend_days (user_id, day) values (:user, :day) on conflict do nothing")
                .param("user", user.getId())
                .param("day", day)
                .update();
    }

    @DeleteMapping("/{day}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unmark(
            @AuthenticationPrincipal User user, @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day) {
        if (day.getYear() < 1970 || day.getYear() > 9999) {
            return;
        }
        jdbc.sql("delete from no_spend_days where user_id = :user and day = :day")
                .param("user", user.getId())
                .param("day", day)
                .update();
    }
}
