package com.finlog.reminder;

import com.finlog.common.Signer;
import com.finlog.config.FinLogProperties;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Signed links that turn reminder emails off without signing in. They can do nothing else, and don't expire. */
@Component
@RequiredArgsConstructor
class UnsubscribeLinks {

    private static final String PURPOSE = "reminder-unsubscribe";
    private static final int ID_BYTES = 16;

    private final Signer signer;
    private final FinLogProperties properties;

    String linkFor(UUID userId) {
        return properties.publicUrl().replaceAll("/+$", "") + "/reminders/unsubscribe?token=" + tokenFor(userId);
    }

    String tokenFor(UUID userId) {
        byte[] id = bytes(userId);
        byte[] signature = signer.sign(PURPOSE, id);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                ByteBuffer.allocate(id.length + signature.length).put(id).put(signature).array());
    }

    Optional<UUID> read(String token) {
        byte[] all;
        try {
            all = Base64.getUrlDecoder().decode(token);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (all.length <= ID_BYTES) {
            return Optional.empty();
        }
        byte[] id = Arrays.copyOf(all, ID_BYTES);
        if (!signer.matches(PURPOSE, id, Arrays.copyOfRange(all, ID_BYTES, all.length))) {
            return Optional.empty();
        }
        ByteBuffer buffer = ByteBuffer.wrap(id);
        return Optional.of(new UUID(buffer.getLong(), buffer.getLong()));
    }

    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(ID_BYTES)
                .putLong(id.getMostSignificantBits())
                .putLong(id.getLeastSignificantBits())
                .array();
    }
}
