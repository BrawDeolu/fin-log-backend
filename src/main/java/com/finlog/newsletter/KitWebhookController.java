package com.finlog.newsletter;

import com.finlog.common.Signer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Public, but every delivery must carry Kit's signature. Someone who unsubscribes in an email is turned off here too. */
@RestController
@RequiredArgsConstructor
public class KitWebhookController {

    private static final long TOLERANCE_SECONDS = 300;
    private static final Set<String> STOPS = Set.of("subscriber.unsubscribed", "subscriber.complained");

    private final KitProperties properties;
    private final NewsletterService newsletter;
    private final ObjectMapper objectMapper;

    /** The signature covers the exact bytes, so the body is read raw. Repeated deliveries change nothing. */
    @PostMapping("/webhooks/kit")
    public ResponseEntity<Map<String, Object>> receive(
            @RequestHeader(name = "X-Kit-Signature", defaultValue = "") String signature,
            @RequestBody(required = false) byte[] body) {
        if (body == null || !isFromKit(signature, body, properties.webhookSecret(), Instant.now())) {
            return ResponseEntity.status(401).body(Map.of("error", "Bad signature"));
        }
        JsonNode delivery;
        try {
            delivery = objectMapper.readTree(body);
        } catch (JacksonException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "Not JSON"));
        }
        for (JsonNode event : delivery.path("events")) {
            String email = event.path("data").path("subscriber").path("email_address").asString("");
            if (STOPS.contains(event.path("type").asString("")) && !email.isBlank()) {
                newsletter.unsubscribedInKit(email, time(event.path("created").asString("")));
            }
        }
        return ResponseEntity.ok(Map.of());
    }

    private static Instant time(String value) {
        try {
            return Instant.parse(value);
        } catch (DateTimeException e) {
            return Instant.now();
        }
    }

    /** {@code t=<unix seconds>,v1=<hex>}; there are two v1 values while the secret is being changed. */
    static boolean isFromKit(String header, byte[] body, String secret, Instant now) {
        if (!KitProperties.isSet(secret)) {
            return false;
        }
        String[] parts = header.split(",");
        String timestamp = "";
        for (String part : parts) {
            if (part.strip().startsWith("t=")) {
                timestamp = part.strip().substring(2);
            }
        }
        if (!timestamp.matches("\\d{1,12}")
                || Math.abs(now.getEpochSecond() - Long.parseLong(timestamp)) > TOLERANCE_SECONDS) {
            return false;
        }
        byte[] prefix = (timestamp + ".").getBytes(StandardCharsets.UTF_8);
        byte[] signed = new byte[prefix.length + body.length];
        System.arraycopy(prefix, 0, signed, 0, prefix.length);
        System.arraycopy(body, 0, signed, prefix.length, body.length);
        byte[] expected = HexFormat.of()
                .formatHex(Signer.hmac(secret.getBytes(StandardCharsets.UTF_8), signed))
                .getBytes(StandardCharsets.UTF_8);
        boolean matches = false;
        for (String part : parts) {
            if (part.strip().startsWith("v1=")) {
                matches |= MessageDigest.isEqual(expected, part.strip().substring(3).getBytes(StandardCharsets.UTF_8));
            }
        }
        return matches;
    }
}
