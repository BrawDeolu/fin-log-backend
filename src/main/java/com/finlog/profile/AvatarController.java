package com.finlog.profile;

import com.finlog.user.User;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
public class AvatarController {

    private final AvatarService avatarService;
    private final AvatarStorage avatarStorage;

    /** Raw JPEG body, up to 2 MB. */
    @PostMapping(value = "/profile/avatar", consumes = MediaType.IMAGE_JPEG_VALUE)
    public Map<String, Object> upload(@AuthenticationPrincipal User user, HttpServletRequest request)
            throws IOException {
        if (request.getContentLengthLong() > AvatarService.MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "That photo is too big. Keep it under 2 MB.");
        }
        // Read one byte past the limit so a missing or wrong Content-Length can't slip a big body through.
        byte[] body = request.getInputStream().readNBytes(AvatarService.MAX_BYTES + 1);
        return avatarService.upload(user, body);
    }

    @DeleteMapping("/profile/avatar")
    public Map<String, Object> remove(@AuthenticationPrincipal User user) {
        avatarService.remove(user);
        return Map.of("ok", true);
    }

    /**
     * The photo itself. Public so an {@code <img>} tag can load it without a header; the random key in
     * the file name is the secret, and it changes on every upload.
     */
    @GetMapping("/avatars/{file}")
    public ResponseEntity<byte[]> get(@PathVariable String file) {
        String key = file.endsWith(".jpg") ? file.substring(0, file.length() - 4) : file;
        return avatarStorage
                .read(key)
                .map(bytes -> ResponseEntity.ok()
                        .contentType(MediaType.IMAGE_JPEG)
                        .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable())
                        .body(bytes))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
