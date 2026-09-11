package com.finlog.insight;

import com.finlog.insight.dto.AdviceRequest;
import com.finlog.insight.dto.AdviceResponse;
import com.finlog.insight.dto.InsightResponse;
import com.finlog.user.User;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/insights")
@RequiredArgsConstructor
public class InsightController {

    private final InsightService insightService;

    @GetMapping
    public List<InsightResponse> list(@AuthenticationPrincipal User user) {
        return insightService.list(user);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal User user, @PathVariable UUID id) {
        insightService.delete(user, id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/advice")
    public ResponseEntity<AdviceResponse> getAdvice(
            @AuthenticationPrincipal User user, @Valid @RequestBody AdviceRequest request) {
        AdviceResponse response = insightService.getAdvice(user, request);
        return response.ok() ? ResponseEntity.ok(response) : ResponseEntity.badRequest().body(response);
    }
}
