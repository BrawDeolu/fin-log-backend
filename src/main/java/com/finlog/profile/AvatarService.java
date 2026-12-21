package com.finlog.profile;

import com.finlog.user.User;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class AvatarService {

    public static final int MAX_BYTES = 2 * 1024 * 1024;

    private final ProfileRepository profileRepository;
    private final AvatarStorage storage;

    @Transactional
    public Map<String, Object> upload(User user, byte[] jpeg) {
        if (jpeg.length > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "That photo is too big. Keep it under 2 MB.");
        }
        if (jpeg.length < 4
                || (jpeg[0] & 0xFF) != 0xFF
                || (jpeg[1] & 0xFF) != 0xD8
                || (jpeg[2] & 0xFF) != 0xFF) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That doesn't look like a JPEG photo.");
        }
        Profile profile = find(user);
        String old = profile.getAvatarKey();
        profile.setAvatarKey(storage.save(jpeg));
        storage.delete(old);
        return Map.of("avatarUrl", storage.urlFor(profile));
    }

    @Transactional
    public void remove(User user) {
        Profile profile = find(user);
        String old = profile.getAvatarKey();
        profile.setAvatarKey(null);
        storage.delete(old);
    }

    private Profile find(User user) {
        return profileRepository
                .findByUserId(user.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Profile not found"));
    }
}
