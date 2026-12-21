package com.finlog.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Remembers the path of every 5xx answer for the admin status page. Kept in memory (a restart clears it),
 * so a database outage can't make error tracking itself fail.
 */
@Component
public class ServerErrorTracker extends OncePerRequestFilter {

    private static final int MAX_KEPT = 5000;

    public record PathCount(String path, long count) {
    }

    public record Summary(long count, List<PathCount> topPaths) {
    }

    private record Hit(Instant at, String path) {
    }

    private final ConcurrentLinkedDeque<Hit> hits = new ConcurrentLinkedDeque<>();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } catch (ServletException | IOException | RuntimeException e) {
            record(request);
            throw e;
        }
        if (response.getStatus() >= 500) {
            record(request);
        }
    }

    private void record(HttpServletRequest request) {
        String path = request.getRequestURI();
        String context = request.getContextPath();
        if (context != null && !context.isEmpty() && path.startsWith(context)) {
            path = path.substring(context.length());
        }
        // Ids would make every path unique.
        path = path.replaceAll("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}", "{id}");
        hits.add(new Hit(Instant.now(), path.length() > 200 ? path.substring(0, 200) : path));
        while (hits.size() > MAX_KEPT) {
            hits.pollFirst();
        }
    }

    public Summary last24Hours() {
        Instant since = Instant.now().minus(Duration.ofHours(24));
        Map<String, Long> byPath = hits.stream()
                .filter(h -> h.at().isAfter(since))
                .collect(Collectors.groupingBy(Hit::path, Collectors.counting()));
        List<PathCount> top = byPath.entrySet().stream()
                .map(e -> new PathCount(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingLong(PathCount::count).reversed().thenComparing(PathCount::path))
                .limit(10)
                .toList();
        return new Summary(byPath.values().stream().mapToLong(Long::longValue).sum(), top);
    }
}
