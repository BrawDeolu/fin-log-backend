package com.finlog.admin;

import com.finlog.user.User;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/admin/users")
@RequiredArgsConstructor
public class AdminUserController {

    private static final Map<String, Object> OK = Map.of("ok", true);

    public record DeleteRequest(String confirm, @Size(max = 300) String reason) {
    }

    public record DisableRequest(@NotBlank @Size(min = 3, max = 300) String reason) {
    }

    private final AdminUserService userService;

    @GetMapping
    public AdminUserService.UserPage list(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate signedUpFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate signedUpTo,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) Integer page) {
        if (q != null && q.length() > 120) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Search is too long.");
        }
        return userService.list(q, status, signedUpFrom, signedUpTo, sort, page);
    }

    @GetMapping("/{userId}")
    public AdminUserService.UserDetail get(@PathVariable UUID userId) {
        return userService.get(userId);
    }

    @DeleteMapping("/{userId}")
    public Map<String, Object> delete(
            @AuthenticationPrincipal User admin, @PathVariable UUID userId, @Valid @RequestBody DeleteRequest request) {
        userService.delete(admin, userId, request.confirm(), request.reason());
        return OK;
    }

    @PostMapping("/{userId}/resend-confirmation")
    public Map<String, Object> resendConfirmation(@AuthenticationPrincipal User admin, @PathVariable UUID userId) {
        userService.resendConfirmation(admin, userId);
        return OK;
    }

    @PostMapping("/{userId}/signout")
    public Map<String, Object> signOut(@AuthenticationPrincipal User admin, @PathVariable UUID userId) {
        userService.signOut(admin, userId);
        return OK;
    }

    @PostMapping("/{userId}/disable")
    public Map<String, Object> disable(
            @AuthenticationPrincipal User admin, @PathVariable UUID userId, @Valid @RequestBody DisableRequest request) {
        userService.disable(admin, userId, request.reason());
        return OK;
    }

    @PostMapping("/{userId}/enable")
    public Map<String, Object> enable(@AuthenticationPrincipal User admin, @PathVariable UUID userId) {
        userService.enable(admin, userId);
        return OK;
    }
}
