package com.finlog.admin;

import com.finlog.admin.AdminTeamService.TeamMember;
import com.finlog.user.User;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Roles are enforced in SecurityConfig: GET needs viewer or admin, anything else needs admin. */
@RestController
@RequestMapping("/admin")
@RequiredArgsConstructor
public class AdminTeamController {

    public record AddMemberRequest(
            @NotBlank @Email String email, @NotBlank @Pattern(regexp = "viewer|admin") String role) {
    }

    private final AdminTeamService teamService;
    private final AuditService auditService;

    @GetMapping("/team")
    public List<TeamMember> team() {
        return teamService.list();
    }

    @PostMapping("/team")
    public TeamMember add(@AuthenticationPrincipal User admin, @Valid @RequestBody AddMemberRequest request) {
        return teamService.add(admin, request.email(), request.role());
    }

    @DeleteMapping("/team/{userId}")
    public Map<String, Object> remove(@AuthenticationPrincipal User admin, @PathVariable UUID userId) {
        teamService.remove(admin, userId);
        return Map.of("ok", true);
    }

    @GetMapping("/audit")
    public AuditService.AuditPage audit(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) UUID adminId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) Integer page) {
        return auditService.list(from, to, adminId, action, page);
    }
}
