package com.finlog.mcp;

import com.finlog.user.User;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** What the FinLog app calls (normal signed-in user token): the consent screen and Connected apps. */
@RestController
@RequiredArgsConstructor
public class ConnectController {

    public record AnswerRequest(Boolean approve, List<String> scopes) {
    }

    private final ConnectionService connections;

    @GetMapping("/connect/requests/{id}")
    public ConnectionService.ConnectRequestView get(@AuthenticationPrincipal User user, @PathVariable UUID id) {
        return connections.view(user.getId(), id);
    }

    @PostMapping("/connect/requests/{id}")
    public Map<String, String> answer(
            @AuthenticationPrincipal User user, @PathVariable UUID id, @RequestBody AnswerRequest body) {
        if (body.approve() == null) {
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST, "approve is required.");
        }
        return Map.of("redirectUrl", connections.answer(user.getId(), id, body.approve(), body.scopes()));
    }

    @GetMapping("/connections")
    public List<ConnectionService.ConnectionView> list(@AuthenticationPrincipal User user) {
        return connections.list(user.getId());
    }

    @DeleteMapping("/connections/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal User user, @PathVariable UUID id) {
        connections.delete(user.getId(), id);
    }
}
