package com.finlog.tracking;

import com.finlog.user.User;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Public. A valid access token is optional: without one the events are saved without a user. */
@RestController
@RequiredArgsConstructor
public class EventController {

    private final EventService eventService;

    @PostMapping("/events")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> record(
            @AuthenticationPrincipal User user, @Valid @RequestBody EventBatch batch, HttpServletRequest request) {
        eventService.record(batch, user, clientAddress(request));
        return Map.of("ok", true);
    }

    /** Behind nginx, X-Real-IP is set by the proxy (see deploy/nginx-finlog.conf). */
    private static String clientAddress(HttpServletRequest request) {
        String real = request.getHeader("X-Real-IP");
        return real != null && !real.isBlank() ? real.trim() : request.getRemoteAddr();
    }
}
