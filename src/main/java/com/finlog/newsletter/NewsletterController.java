package com.finlog.newsletter;

import com.finlog.mcp.McpCrypto;
import com.finlog.mcp.McpRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Public: the landing page's newsletter form. */
@RestController
@RequiredArgsConstructor
public class NewsletterController {

    private static final int PER_MINUTE = 5;
    private static final int PER_HOUR = 20;

    public record SubscribeRequest(
            @NotBlank @Email @Size(max = 254) @Pattern(regexp = ".+@.+\\..+", message = "must be a well-formed email address")
                    String email,
            @Pattern(regexp = "[a-z0-9_-]{1,20}") String source) {

        public SubscribeRequest {
            email = email == null ? null : email.trim();
            source = source == null ? "landing" : source;
        }
    }

    private final NewsletterService newsletter;
    private final McpRateLimiter limiter;

    /** The answer is the same for an address that is already on the list. */
    @PostMapping("/newsletter/subscribe")
    public ResponseEntity<Map<String, Object>> subscribe(
            @Valid @RequestBody SubscribeRequest request, HttpServletRequest http) {
        String address = McpCrypto.clientAddress(http);
        long wait = limiter.tryAcquire("newsletter-minute:" + address, PER_MINUTE, Duration.ofMinutes(1));
        if (wait == 0) {
            wait = limiter.tryAcquire("newsletter-hour:" + address, PER_HOUR, Duration.ofHours(1));
        }
        if (wait > 0) {
            return ResponseEntity.status(429)
                    .header("Retry-After", String.valueOf(wait))
                    .body(Map.of("error", "Too many tries. Wait a little and try again."));
        }
        newsletter.signUpFromLanding(request.email(), request.source(), address);
        return ResponseEntity.ok(Map.of());
    }
}
