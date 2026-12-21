package com.finlog.ai;

import com.finlog.user.User;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes one row per call to an AI provider: time, feature, model, token or audio counts, outcome, duration
 * and the signed-in user. Never the prompt or the reply. It runs in its own transaction and never throws, so
 * a failed call is still recorded and recording can't break the request.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AiCallRecorder {

    public static final String LOG = "log";
    public static final String ADVICE = "advice";
    public static final String TRANSCRIBE = "transcribe";

    private final JdbcClient jdbc;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(
            String feature, String model, int inputTokens, int outputTokens, double audioSeconds, boolean success,
            String error, long durationMs) {
        try {
            jdbc.sql("""
                            insert into ai_calls(id, at, feature, model, input_tokens, output_tokens, audio_seconds,
                                                 success, error, duration_ms, user_id)
                            values (:id, now(), :feature, :model, :in, :out, :audio, :success, :error, :ms, :user)
                            """)
                    .param("id", UUID.randomUUID())
                    .param("feature", feature)
                    .param("model", model == null || model.isBlank() ? "unknown" : model)
                    .param("in", inputTokens)
                    .param("out", outputTokens)
                    .param("audio", audioSeconds)
                    .param("success", success)
                    .param("error", error == null ? null : error.substring(0, Math.min(error.length(), 200)),
                            java.sql.Types.VARCHAR)
                    .param("ms", (int) Math.min(durationMs, Integer.MAX_VALUE))
                    .param("user", currentUserId(), java.sql.Types.OTHER)
                    .update();
        } catch (RuntimeException e) {
            log.warn("Could not record an AI call: {}", e.getMessage());
        }
    }

    private static UUID currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof User user ? user.getId() : null;
    }
}
