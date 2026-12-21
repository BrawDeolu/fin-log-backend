package com.finlog.admin;

import com.finlog.user.User;
import com.finlog.user.UserRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class AdminTeamService {

    public record TeamMember(UUID userId, String email, String role, Instant addedAt, Instant lastActiveAt) {
    }

    private final UserRepository userRepository;
    private final AuditService auditService;

    @Transactional(readOnly = true)
    public List<TeamMember> list() {
        return userRepository.findTeam().stream().map(AdminTeamService::toMember).toList();
    }

    @Transactional
    public TeamMember add(User admin, String rawEmail, String role) {
        User user = userRepository
                .findByEmail(rawEmail.trim().toLowerCase())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No FinLog account uses that email."));
        if (user.getId().equals(admin.getId()) && !"admin".equals(role)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You can't remove your own access.");
        }
        if (!role.equals(user.getRole())) {
            user.setRole(role);
            user.setRoleUpdatedAt(Instant.now());
        }
        auditService.record(admin, "team.add", user, "Role: " + role);
        return toMember(user);
    }

    @Transactional
    public void remove(User admin, UUID userId) {
        if (userId.equals(admin.getId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You can't remove your own access.");
        }
        User user = userRepository
                .findById(userId)
                .filter(u -> !"user".equals(u.getRole()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "That person isn't on the team."));
        String previous = user.getRole();
        user.setRole("user");
        user.setRoleUpdatedAt(Instant.now());
        auditService.record(admin, "team.remove", user, "Was " + previous);
    }

    private static TeamMember toMember(User u) {
        Instant added = u.getRoleUpdatedAt() != null ? u.getRoleUpdatedAt() : u.getCreatedAt();
        return new TeamMember(u.getId(), u.getEmail(), u.getRole(), added, u.getLastSignInAt());
    }
}
