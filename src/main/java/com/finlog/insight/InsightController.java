package com.finlog.insight;

import com.finlog.insight.dto.AdviceRequest;
import com.finlog.insight.dto.AdviceResponse;
import com.finlog.insight.dto.InsightResponse;
import com.finlog.common.RateLimits;
import com.finlog.user.User;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/insights")
@RequiredArgsConstructor
public class InsightController {

    private final InsightService insightService;
    private final RateLimits rateLimits;

    @GetMapping
    public List<InsightResponse> list(@AuthenticationPrincipal User user) {
        return insightService.list(user);
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@AuthenticationPrincipal User user, @PathVariable UUID id) {
        insightService.delete(user, id);
        return Map.of("ok", true);
    }

    /** The contract answers every 400 from /advice with an AdviceResult, so bad input does too. */
    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    public ResponseEntity<AdviceResponse> badAdviceRequest(Exception ex) {
        String message = ex instanceof MethodArgumentNotValidException invalid
                ? invalid.getBindingResult().getFieldErrors().stream()
                        .findFirst()
                        .map(f -> f.getField() + " " + f.getDefaultMessage())
                        .orElse("Invalid request")
                : "Request body is missing or malformed";
        return ResponseEntity.badRequest().body(AdviceResponse.failure(message));
    }

    @PostMapping("/advice")
    public ResponseEntity<AdviceResponse> getAdvice(
            @AuthenticationPrincipal User user, @Valid @RequestBody AdviceRequest request) {
        rateLimits.checkAi(user.getId(), RateLimits.Ai.ADVICE);
        AdviceResponse response = insightService.getAdvice(user, request);
        return response.ok() ? ResponseEntity.ok(response) : ResponseEntity.badRequest().body(response);
    }
}
