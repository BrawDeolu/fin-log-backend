package com.finlog.fx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class FxServiceTest {

    private static class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-21T10:00:00Z");

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final MutableClock clock = new MutableClock();
    private final AtomicInteger calls = new AtomicInteger();
    private boolean failing = false;

    private final FxService service = new FxService(
            base -> {
                calls.incrementAndGet();
                if (failing) {
                    throw new IllegalStateException("down");
                }
                return new FxService.Rates(base, Map.of("USD", new BigDecimal("0.001")), clock.instant());
            },
            clock);

    @Test
    void ratesAreCachedForAnHour() {
        service.rates("NGN");
        service.rates("ngn");
        assertThat(calls.get()).isEqualTo(1);

        clock.now = clock.now.plus(Duration.ofMinutes(61));
        service.rates("NGN");
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void staleRatesBeatAnOutage() {
        service.rates("NGN");
        clock.now = clock.now.plus(Duration.ofHours(3));
        failing = true;

        assertThat(service.rates("NGN").rates()).containsKey("USD");
    }

    @Test
    void noRatesAtAllIsA503() {
        failing = true;
        assertThatThrownBy(() -> service.rates("NGN"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(503));
    }

    @Test
    void homeRateInvertsTheBaseRate() {
        assertThat(service.homeRate("NGN", "USD")).isEqualByComparingTo("1000");
        assertThat(service.homeRate("NGN", "NGN")).isEqualByComparingTo("1");
        assertThat(service.homeRate("NGN", "XXX")).isNull();
    }
}
