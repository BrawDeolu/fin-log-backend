package com.finlog.common;

import com.finlog.config.FinLogProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Keyed hashes for links and stored addresses. Each purpose gets its own key derived from JWT_SECRET, so a value
 * made for one purpose is worthless for another. Changing JWT_SECRET ends every link made before.
 */
@Component
public class Signer {

    private final byte[] secret;

    public Signer(FinLogProperties properties) {
        this.secret = properties.jwt().secret().getBytes(StandardCharsets.UTF_8);
    }

    public byte[] sign(String purpose, byte[] data) {
        return hmac(hmac(secret, purpose.getBytes(StandardCharsets.UTF_8)), data);
    }

    public boolean matches(String purpose, byte[] data, byte[] signature) {
        return MessageDigest.isEqual(sign(purpose, data), signature);
    }

    public static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
