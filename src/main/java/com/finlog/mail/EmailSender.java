package com.finlog.mail;

import com.finlog.config.FinLogProperties;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

/**
 * Sends plain-text emails through Resend's HTTP API when {@code RESEND_API_KEY} is set, otherwise
 * over SMTP when {@code SPRING_MAIL_HOST} is set. With neither, the email is logged instead so
 * local development works without a mail provider.
 */
@Slf4j
@Component
public class EmailSender {

    private static final Duration RESEND_TIMEOUT = Duration.ofSeconds(10);
    /** Resend rejects API requests without a User-Agent (403). */
    private static final String USER_AGENT = "finlog-api";

    private final RestClient resend;
    private final JavaMailSender mailSender;
    private final String from;
    private volatile Instant lastSentAt;
    private final java.util.concurrent.ConcurrentLinkedDeque<Instant> failures = new java.util.concurrent.ConcurrentLinkedDeque<>();

    public EmailSender(ObjectProvider<JavaMailSender> mailSender, FinLogProperties properties) {
        this.from = properties.mail().from();
        FinLogProperties.Resend resendConfig = properties.mail().resend();
        if (resendConfig != null && resendConfig.apiKey() != null && !resendConfig.apiKey().isBlank()) {
            JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                    HttpClient.newBuilder().connectTimeout(RESEND_TIMEOUT).build());
            requestFactory.setReadTimeout(RESEND_TIMEOUT);
            this.resend = RestClient.builder()
                    .baseUrl(resendConfig.baseUrl())
                    // Buffered so the request carries Content-Length instead of a chunked body.
                    .requestFactory(new BufferingClientHttpRequestFactory(requestFactory))
                    .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + resendConfig.apiKey())
                    .defaultHeader(HttpHeaders.USER_AGENT, USER_AGENT)
                    .build();
            this.mailSender = null;
        } else {
            this.resend = null;
            this.mailSender = mailSender.getIfAvailable();
        }
    }

    public void send(String to, String subject, String body) {
        try {
            if (resend != null) {
                sendWithResend(to, subject, body);
            } else if (mailSender != null) {
                sendWithSmtp(to, subject, body);
            } else {
                log.warn("No email provider configured; email not sent.\nTo: {}\nSubject: {}\n\n{}", to, subject, body);
                return;
            }
            lastSentAt = Instant.now();
        } catch (ResponseStatusException e) {
            failures.add(Instant.now());
            while (failures.size() > 1000) {
                failures.pollFirst();
            }
            throw e;
        }
    }

    /** False when emails are only written to the log (no provider set). */
    public boolean isConfigured() {
        return resend != null || mailSender != null;
    }

    public Instant lastSentAt() {
        return lastSentAt;
    }

    public long failuresSince(Instant since) {
        return failures.stream().filter(t -> t.isAfter(since)).count();
    }

    /**
     * POST /emails. A server error or network failure is retried once with the same
     * Idempotency-Key, so Resend never delivers the email twice.
     */
    private void sendWithResend(String to, String subject, String body) {
        Map<String, Object> request = Map.of("from", from, "to", List.of(to), "subject", subject, "text", body);
        String idempotencyKey = UUID.randomUUID().toString();
        for (int attempt = 1; ; attempt++) {
            try {
                resend.post()
                        .uri("/emails")
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(request)
                        .retrieve()
                        .toBodilessEntity();
                return;
            } catch (HttpServerErrorException | ResourceAccessException e) {
                if (attempt == 2) {
                    log.error("Resend failed to send email to {} after retry", to, e);
                    throw unavailable();
                }
                log.warn("Resend error sending email to {}, retrying once: {}", to, e.getMessage());
            } catch (RestClientResponseException e) {
                // 4xx: bad API key, unverified sending domain, quota/rate limit... retrying won't help.
                log.error("Resend rejected email to {}: {} {}", to, e.getStatusCode().value(), e.getResponseBodyAsString());
                throw unavailable();
            }
        }
    }

    private void sendWithSmtp(String to, String subject, String body) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject(subject);
        message.setText(body);
        try {
            mailSender.send(message);
        } catch (MailException e) {
            log.error("Failed to send email to {}", to, e);
            throw unavailable();
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Could not send email. Try again shortly.");
    }
}
