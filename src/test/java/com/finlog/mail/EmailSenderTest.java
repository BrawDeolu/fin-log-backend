package com.finlog.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.finlog.config.FinLogProperties;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Runs EmailSender against a fake Resend API on localhost. */
class EmailSenderTest {

    private record Received(String method, String path, Map<String, List<String>> headers, String body) {
    }

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final List<Received> requests = new ArrayList<>();
    /** Status codes the fake server answers with, in order; then 200. */
    private final ConcurrentLinkedQueue<Integer> responses = new ConcurrentLinkedQueue<>();
    private HttpServer server;

    @BeforeEach
    void startFakeResend() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            synchronized (requests) {
                requests.add(new Received(
                        exchange.getRequestMethod(), exchange.getRequestURI().getPath(), exchange.getRequestHeaders(), body));
            }
            Integer status = responses.poll();
            int code = status == null ? 200 : status;
            byte[] response = (code == 200
                            ? "{\"id\":\"49a3999c-0ce1-4ea6-ab68-afcd6dc2e794\"}"
                            : "{\"statusCode\":" + code + ",\"name\":\"validation_error\",\"message\":\"The finlog.test domain is not verified.\"}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(code, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopFakeResend() {
        server.stop(0);
    }

    private EmailSender sender(String apiKey, String baseUrl) {
        FinLogProperties properties = new FinLogProperties(
                null, null, null, null,
                new FinLogProperties.Mail("FinLog <hello@finlog.test>", new FinLogProperties.Resend(apiKey, baseUrl)),
                null, null, null, null, null, null);
        @SuppressWarnings("unchecked")
        ObjectProvider<JavaMailSender> noSmtp = mock(ObjectProvider.class);
        return new EmailSender(noSmtp, properties);
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Test
    void sendsTheRequestResendExpects() {
        sender("re_test_123", baseUrl()).send("user@example.com", "Confirm your FinLog account", "Hello there");

        assertThat(requests).hasSize(1);
        Received request = requests.getFirst();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/emails");
        assertThat(request.headers().get("Authorization")).containsExactly("Bearer re_test_123");
        assertThat(request.headers().get("User-agent")).containsExactly("finlog-api");
        assertThat(request.headers().get("Content-type").getFirst()).startsWith("application/json");
        assertThat(request.headers().get("Idempotency-key").getFirst()).isNotBlank();
        assertThat(request.headers().get("Content-length")).isNotNull();
        assertThat(request.headers().get("Transfer-encoding")).isNull();

        JsonNode json = objectMapper.readTree(request.body());
        assertThat(json.path("from").asText()).isEqualTo("FinLog <hello@finlog.test>");
        assertThat(json.path("to").isArray()).isTrue();
        assertThat(json.path("to").get(0).asText()).isEqualTo("user@example.com");
        assertThat(json.path("subject").asText()).isEqualTo("Confirm your FinLog account");
        assertThat(json.path("text").asText()).isEqualTo("Hello there");
    }

    @Test
    void clientErrorFailsWithoutRetry() {
        responses.add(403);

        assertThatThrownBy(() -> sender("re_test_123", baseUrl()).send("user@example.com", "s", "b"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Could not send email");
        assertThat(requests).hasSize(1);
    }

    @Test
    void serverErrorIsRetriedOnceWithTheSameIdempotencyKey() {
        responses.add(500);

        sender("re_test_123", baseUrl()).send("user@example.com", "s", "b");

        assertThat(requests).hasSize(2);
        assertThat(requests.get(1).headers().get("Idempotency-key"))
                .isEqualTo(requests.get(0).headers().get("Idempotency-key"));
    }

    @Test
    void repeatedServerErrorsFail() {
        responses.add(500);
        responses.add(503);

        assertThatThrownBy(() -> sender("re_test_123", baseUrl()).send("user@example.com", "s", "b"))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(requests).hasSize(2);
    }

    @Test
    void unreachableApiFails() {
        String deadUrl = baseUrl();
        server.stop(0);

        assertThatThrownBy(() -> sender("re_test_123", deadUrl).send("user@example.com", "s", "b"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void withoutApiKeyOrSmtpTheEmailIsOnlyLogged() {
        sender("", baseUrl()).send("user@example.com", "s", "b");

        assertThat(requests).isEmpty();
    }

    @Test
    void sendsHtmlHeadersAndTheGivenKey() {
        sender("re_test_123", baseUrl()).send(new EmailSender.Message(
                "user@example.com", "s", "plain", "<p>rich</p>", Map.of("List-Unsubscribe", "<https://x>"), "key-1"));

        JsonNode json = objectMapper.readTree(requests.getFirst().body());
        assertThat(json.path("text").asText()).isEqualTo("plain");
        assertThat(json.path("html").asText()).isEqualTo("<p>rich</p>");
        assertThat(json.path("headers").path("List-Unsubscribe").asText()).isEqualTo("<https://x>");
        assertThat(requests.getFirst().headers().get("Idempotency-key")).containsExactly("key-1");
    }

    @Test
    void sendsBothVersionsOverSmtp() throws Exception {
        JavaMailSender smtp = mock(JavaMailSender.class);
        jakarta.mail.internet.MimeMessage mime = new jakarta.mail.internet.MimeMessage((jakarta.mail.Session) null);
        org.mockito.Mockito.when(smtp.createMimeMessage()).thenReturn(mime);
        @SuppressWarnings("unchecked")
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        org.mockito.Mockito.when(provider.getIfAvailable()).thenReturn(smtp);
        FinLogProperties properties = new FinLogProperties(null, null, null, null,
                new FinLogProperties.Mail("FinLog <hello@finlog.test>", null), null, null, null, null, null, null);

        new EmailSender(provider, properties).send(new EmailSender.Message(
                "user@example.com", "s", "plain", "<p>rich</p>", Map.of("List-Unsubscribe", "<https://x>"), "key-1"));

        org.mockito.Mockito.verify(smtp).send(mime);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        mime.writeTo(out);
        assertThat(out.toString(StandardCharsets.UTF_8)).contains("plain", "<p>rich</p>", "List-Unsubscribe: <https://x>");
    }
}
