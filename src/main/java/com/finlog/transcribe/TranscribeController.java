package com.finlog.transcribe;

import com.finlog.common.RateLimits;
import com.finlog.user.User;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
public class TranscribeController {

    private final TranscribeService transcribeService;
    private final RateLimits rateLimits;

    /** Raw {@code audio/webm} or {@code audio/mp4} body. */
    @PostMapping(value = "/transcribe", consumes = {"audio/webm", "audio/mp4"})
    public Map<String, Object> transcribe(@AuthenticationPrincipal User user, HttpServletRequest request)
            throws IOException {
        rateLimits.checkAi(user.getId(), RateLimits.Ai.TRANSCRIBE);
        if (request.getContentLengthLong() > TranscribeService.MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "That recording is too long. Keep it under 2 minutes.");
        }
        byte[] audio = request.getInputStream().readNBytes(TranscribeService.MAX_BYTES + 1);
        return transcribeService.transcribe(audio, MediaType.parseMediaType(request.getContentType()));
    }
}
