package com.finlog.transaction;

import com.finlog.transaction.dto.LogEntryRequest;
import com.finlog.transaction.dto.LogEntryResponse;
import com.finlog.transaction.dto.TransactionResponse;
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
@RequestMapping("/api/transactions")
@RequiredArgsConstructor
public class TransactionController {

    private final TransactionService transactionService;

    @GetMapping
    public List<TransactionResponse> list(@AuthenticationPrincipal User user) {
        return transactionService.list(user);
    }

    @PostMapping("/log")
    public ResponseEntity<LogEntryResponse> logEntry(
            @AuthenticationPrincipal User user, @Valid @RequestBody LogEntryRequest request) {
        LogEntryResponse response = transactionService.logEntry(user, request);
        return response.ok() ? ResponseEntity.ok(response) : ResponseEntity.badRequest().body(response);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal User user, @PathVariable UUID id) {
        transactionService.delete(user, id);
        return ResponseEntity.noContent().build();
    }
}
