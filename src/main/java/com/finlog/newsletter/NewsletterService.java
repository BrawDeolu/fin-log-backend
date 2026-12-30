package com.finlog.newsletter;

import com.finlog.common.Signer;
import com.finlog.profile.Profile;
import com.finlog.profile.ProfileRepository;
import com.finlog.user.User;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Who agreed to the newsletter. Kit does the sending; see {@link KitOutbox}. */
@Service
@RequiredArgsConstructor
public class NewsletterService {

    private final JdbcClient jdbc;
    private final KitOutbox outbox;
    private final ProfileRepository profiles;
    private final Signer signer;

    /** The switch in Profile (or the box at sign-up) was changed. */
    @Transactional
    public void changedInApp(User user, boolean on) {
        if (on) {
            String name = profiles.findByUserId(user.getId()).map(Profile::getDisplayName).orElse(null);
            outbox.subscribeFromApp(user.getEmail(), name);
        } else {
            outbox.unsubscribe(user.getEmail());
        }
    }

    /** Kit then emails them a link to confirm. A repeat looks the same to the caller. */
    @Transactional
    public void signUpFromLanding(String email, String source, String address) {
        String ipHash = HexFormat.of().formatHex(
                signer.sign("newsletter-ip", address.getBytes(StandardCharsets.UTF_8)));
        jdbc.sql("insert into newsletter_signups (id, email, source, ip_hash) values (:id, :email, :source, :ip)"
                        + " on conflict (email) do nothing")
                .param("id", UUID.randomUUID())
                .param("email", KitOutbox.normal(email))
                .param("source", source)
                .param("ip", ipHash)
                .update();
        outbox.subscribeFromLanding(email);
    }

    /** Before the account is deleted. Someone who never signed up isn't in Kit, so there is nothing to undo. */
    @Transactional
    public void accountDeleted(User user) {
        String email = KitOutbox.normal(user.getEmail());
        int signups = jdbc.sql("delete from newsletter_signups where email = :email").param("email", email).update();
        boolean agreed = jdbc.sql("select count(*) from notification_settings"
                        + " where user_id = :user and newsletter_consent_at is not null")
                .param("user", user.getId())
                .query(Long.class)
                .single() > 0;
        if (signups > 0 || agreed) {
            outbox.unsubscribe(email);
        }
    }

    /** They unsubscribed in Kit at {@code at}. Ignored when they have agreed again since. */
    @Transactional
    public void unsubscribedInKit(String email, Instant at) {
        jdbc.sql("""
                        update notification_settings n
                        set email_on = false, newsletter_opted_out_at = :at, updated_at = now()
                        from users u
                        where u.id = n.user_id and lower(u.email) = :email and n.email_on
                          and (n.newsletter_consent_at is null or n.newsletter_consent_at < :at)
                        """)
                .param("email", KitOutbox.normal(email))
                .param("at", Timestamp.from(at))
                .update();
    }
}
