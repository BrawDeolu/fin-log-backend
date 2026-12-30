package com.finlog.transaction;

import com.finlog.transaction.dto.LogEntryRequest;
import com.finlog.transaction.dto.LogEntryResponse;
import com.finlog.transaction.dto.TransactionResponse;
import com.finlog.transaction.dto.UpdateCategoryRequest;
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
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/transactions")
@RequiredArgsConstructor
public class TransactionController {

    private final TransactionService transactionService;
    private final RateLimits rateLimits;

    @GetMapping
    public List<TransactionResponse> list(@AuthenticationPrincipal User user) {
        return transactionService.list(user);
    }

    @PostMapping("/log")
    public ResponseEntity<LogEntryResponse> logEntry(
            @AuthenticationPrincipal User user, @Valid @RequestBody LogEntryRequest request) {
        rateLimits.checkAi(user.getId(), RateLimits.Ai.LOG);
        LogEntryResponse response = transactionService.logEntry(user, request);
        return response.ok() ? ResponseEntity.ok(response) : ResponseEntity.badRequest().body(response);
    }

    /** The contract answers every 400 from /log with a LogResult, so bad input does too. */
    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    public ResponseEntity<LogEntryResponse> badLogRequest(Exception ex) {
        String message = ex instanceof MethodArgumentNotValidException invalid
                ? invalid.getBindingResult().getFieldErrors().stream()
                        .findFirst()
                        .map(f -> f.getField() + " " + f.getDefaultMessage())
                        .orElse("Invalid request")
                : "Request body is missing or malformed";
        return ResponseEntity.badRequest().body(LogEntryResponse.failure(message));
    }

    @PatchMapping("/{id}")
    public TransactionResponse updateCategory(
            @AuthenticationPrincipal User user,
            @PathVariable UUID id,
            @Valid @RequestBody UpdateCategoryRequest request) {
        return transactionService.updateCategory(user, id, request.category());
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@AuthenticationPrincipal User user, @PathVariable UUID id) {
        transactionService.delete(user, id);
        return Map.of("ok", true);
    }
}
