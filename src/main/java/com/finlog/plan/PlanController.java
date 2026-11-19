package com.finlog.plan;

import com.finlog.plan.dto.PlanResponse;
import com.finlog.user.User;
import java.time.DateTimeException;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Budget vs actual. The plan itself is edited through PUT /api/profile. */
@RestController
@RequestMapping("/api/plan")
@RequiredArgsConstructor
public class PlanController {

    /** Months follow the user's clock; most FinLog users are in Nigeria. */
    private static final String DEFAULT_TIME_ZONE = "Africa/Lagos";

    private final PlanService planService;

    /**
     * @param month {@code YYYY-MM}; defaults to the current month in {@code tz}
     * @param tz IANA time zone (e.g. {@code Europe/London}) that month boundaries follow
     */
    @GetMapping
    public PlanResponse get(
            @AuthenticationPrincipal User user,
            @RequestParam(required = false) String month,
            @RequestParam(defaultValue = DEFAULT_TIME_ZONE) String tz) {
        ZoneId zone;
        try {
            zone = ZoneId.of(tz);
        } catch (DateTimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "tz must be an IANA time zone, e.g. Africa/Lagos");
        }
        YearMonth yearMonth;
        try {
            yearMonth = month == null ? YearMonth.now(zone) : YearMonth.parse(month);
        } catch (DateTimeParseException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "month must look like 2026-10");
        }
        return planService.getPlan(user, yearMonth, zone);
    }
}
