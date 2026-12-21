package com.finlog.admin;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Days, weeks (from Monday) and months are all counted in Lagos time. */
final class AdminTime {

    static final ZoneId LAGOS = ZoneId.of("Africa/Lagos");
    static final int PAGE_SIZE = 50;
    private static final long MAX_DAYS = 400;

    private AdminTime() {
    }

    static LocalDate today() {
        return LocalDate.now(LAGOS);
    }

    /** First instant of the day. */
    static Instant start(LocalDate day) {
        return day.atStartOfDay(LAGOS).toInstant();
    }

    /** First instant after the day. */
    static Instant endOf(LocalDate day) {
        return start(day.plusDays(1));
    }

    static void checkRange(LocalDate from, LocalDate to) {
        if (to.isBefore(from)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The end date can't be before the start date.");
        }
        if (ChronoUnit.DAYS.between(from, to) > MAX_DAYS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Pick a period of at most 400 days.");
        }
    }

    static String checkBucket(String bucket) {
        String value = bucket == null ? "day" : bucket;
        if (!value.equals("day") && !value.equals("week") && !value.equals("month")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bucket must be day, week or month.");
        }
        return value;
    }

    static int checkPage(Integer page) {
        int value = page == null ? 1 : page;
        if (value < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Page starts at 1.");
        }
        return value;
    }

    static LocalDate bucketStart(LocalDate day, String bucket) {
        return switch (bucket) {
            case "week" -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case "month" -> day.withDayOfMonth(1);
            default -> day;
        };
    }

    static LocalDate nextBucket(LocalDate bucketStart, String bucket) {
        return switch (bucket) {
            case "week" -> bucketStart.plusWeeks(1);
            case "month" -> bucketStart.plusMonths(1);
            default -> bucketStart.plusDays(1);
        };
    }

    /**
     * SQL that turns a timestamp column into the first Lagos day of its bucket, or one constant date when
     * {@code bucket} is null (a single total). {@code bucket} must already be checked.
     */
    static String bucketKey(String column, String bucket) {
        return bucket == null
                ? "DATE '1970-01-01'"
                : "date_trunc('" + bucket + "', " + column + " AT TIME ZONE 'Africa/Lagos')::date";
    }

    /** Every bucket start from the one holding {@code from} to the one holding {@code to}. */
    static java.util.List<LocalDate> buckets(LocalDate from, LocalDate to, String bucket) {
        java.util.List<LocalDate> result = new java.util.ArrayList<>();
        for (LocalDate d = bucketStart(from, bucket); !d.isAfter(to); d = nextBucket(d, bucket)) {
            result.add(d);
        }
        return result;
    }
}
