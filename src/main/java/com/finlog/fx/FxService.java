package com.finlog.fx;

import com.finlog.config.FinLogProperties;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/** Exchange rates, cached in memory for up to an hour per base currency. */
@Slf4j
@Service
public class FxService {

    static final Duration CACHE_TTL = Duration.ofHours(1);

    public record Rates(String base, Map<String, BigDecimal> rates, Instant asOf) {
    }

    private record Cached(Rates rates, Instant fetchedAt) {
    }

    private final Function<String, Rates> fetcher;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private volatile Instant lastFetchedAt;
    private volatile boolean servingCached;

    /** When rates were last fetched, and whether the last refresh failed so older rates are being served. */
    public record Status(Instant lastFetchedAt, boolean servingCached) {
    }

    public Status status() {
        return new Status(lastFetchedAt, servingCached);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public FxService(FinLogProperties properties) {
        RestClient client = RestClient.builder().baseUrl(properties.fx().baseUrl()).build();
        this.fetcher = base -> fetch(client, base);
        this.clock = Clock.systemUTC();
    }

    FxService(Function<String, Rates> fetcher, Clock clock) {
        this.fetcher = fetcher;
        this.clock = clock;
    }

    /** 1 {@code base} = rates[x] of x. Served from cache for up to an hour; stale data beats an outage. */
    public Rates rates(String base) {
        String key = base.toUpperCase();
        Instant now = clock.instant();
        Cached cached = cache.get(key);
        if (cached != null && cached.fetchedAt().plus(CACHE_TTL).isAfter(now)) {
            return cached.rates();
        }
        try {
            Rates fresh = fetcher.apply(key);
            cache.put(key, new Cached(fresh, now));
            lastFetchedAt = now;
            servingCached = false;
            return fresh;
        } catch (RuntimeException e) {
            if (cached != null) {
                servingCached = true;
                log.warn("Exchange rate refresh for {} failed, serving older rates: {}", key, e.getMessage());
                return cached.rates();
            }
            log.error("Exchange rates for {} unavailable", key, e);
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Exchange rates aren't available right now. Try again shortly.");
        }
    }

    /** True when the provider knows {@code currency}, so it can be converted. */
    public boolean supports(String home, String currency) {
        return home.equalsIgnoreCase(currency) || rates(home).rates().containsKey(currency.toUpperCase());
    }

    /**
     * How much of {@code home} one unit of {@code currency} is worth (the transaction's {@code fxRate}).
     * Null when the provider has no rate for {@code currency}.
     */
    public BigDecimal homeRate(String home, String currency) {
        if (home.equalsIgnoreCase(currency)) {
            return BigDecimal.ONE;
        }
        return homeRate(rates(home), currency);
    }

    public static BigDecimal homeRate(Rates homeRates, String currency) {
        if (homeRates.base().equalsIgnoreCase(currency)) {
            return BigDecimal.ONE;
        }
        BigDecimal perHome = homeRates.rates().get(currency.toUpperCase());
        if (perHome == null || perHome.signum() <= 0) {
            return null;
        }
        return BigDecimal.ONE.divide(perHome, 8, RoundingMode.HALF_UP);
    }

    private static Rates fetch(RestClient client, String base) {
        JsonNode body = client.get().uri("/latest/{base}", base).retrieve().body(JsonNode.class);
        try {
            if (body == null || !"success".equals(body.path("result").asText())) {
                throw new IllegalStateException("provider answered without rates for " + base);
            }
            Map<String, BigDecimal> rates = new ConcurrentHashMap<>();
            body.path("rates").properties().forEach(e -> {
                if (e.getValue().isNumber() && e.getValue().asDouble() > 0) {
                    rates.put(e.getKey(), e.getValue().decimalValue());
                }
            });
            if (rates.isEmpty()) {
                throw new IllegalStateException("provider answered with no rates for " + base);
            }
            long updated = body.path("time_last_update_unix").asLong(0);
            return new Rates(base, Map.copyOf(rates), updated > 0 ? Instant.ofEpochSecond(updated) : Instant.now());
        } catch (RestClientException e) {
            throw new IllegalStateException(e);
        }
    }
}
