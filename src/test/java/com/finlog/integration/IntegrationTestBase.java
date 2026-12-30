package com.finlog.integration;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import com.finlog.ai.AiClient;
import com.finlog.fx.FxService;
import com.finlog.mail.EmailSender;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Boots the whole app against a real Postgres (Flyway and Hibernate validation included) and drives it
 * over HTTP with MockMvc. Only the three things that leave the process are replaced: the AI, the exchange
 * rates and email. One container and one Spring context are shared by every subclass.
 */
@SpringBootTest
@AutoConfigureMockMvc
public abstract class IntegrationTestBase {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    static final Path AVATAR_DIR;
    /** Becomes an admin on sign-in (the ADMIN_EMAILS setting). */
    static final String ADMIN_EMAIL = "root-admin@example.com";

    static {
        POSTGRES.start();
        try {
            AVATAR_DIR = Files.createTempDirectory("finlog-avatars");
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("finlog.storage.avatar-dir", AVATAR_DIR::toString);
        registry.add("finlog.public-url", () -> "https://api.finlog.test/api");
        registry.add("finlog.kit.cron", () -> "-");
        registry.add("finlog.kit.base-url", FakeKit::url);
        registry.add("finlog.kit.api-key", () -> "kit-test-key");
        registry.add("finlog.kit.landing-form-id", () -> "41");
        registry.add("finlog.kit.app-tag-id", () -> "7");
        registry.add("finlog.kit.webhook-secret", () -> "whsec_test");
        registry.add("finlog.reminders.cron", () -> "-");
        registry.add("finlog.admin.emails", () -> ADMIN_EMAIL);
        registry.add("finlog.ai.prices", () -> "{\"test-model\":{\"inputPerMillion\":3,\"outputPerMillion\":15},"
                + "\"test-stt\":{\"audioPerMinute\":0.006}}");
    }

    @Autowired protected MockMvc mvc;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected ObjectMapper json;

    @MockitoBean protected AiClient ai;
    @MockitoBean protected FxService fx;
    @MockitoBean protected EmailSender emailSender;

    /** A signed-in test user. */
    protected record Session(String token, String refreshToken, UUID userId, String email) {
    }

    protected Session register() throws Exception {
        String email = "user-" + UUID.randomUUID() + "@example.com";
        JsonNode body = body(call(HttpMethod.POST, "/auth/register", (String) null, Map.of("email", email, "password", "password123")));
        return new Session(
                body.get("token").asString(),
                body.get("refreshToken").asString(),
                UUID.fromString(body.get("userId").asString()),
                email);
    }

    protected ResultActions call(HttpMethod method, String path, String token, Object body) throws Exception {
        MockHttpServletRequestBuilder req = request(method, path);
        if (token != null) {
            req.header("Authorization", "Bearer " + token);
        }
        if (body != null) {
            req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        return mvc.perform(req);
    }

    protected ResultActions call(HttpMethod method, String path, Session as, Object body) throws Exception {
        return call(method, path, as == null ? null : as.token(), body);
    }

    protected ResultActions call(HttpMethod method, String path, Session as) throws Exception {
        return call(method, path, as, null);
    }

    protected ResultActions raw(String path, Session as, String contentType, byte[] bytes) throws Exception {
        return mvc.perform(request(HttpMethod.POST, path)
                .header("Authorization", "Bearer " + as.token())
                .contentType(contentType)
                .content(bytes));
    }

    protected JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    protected int statusOf(ResultActions result) {
        return result.andReturn().getResponse().getStatus();
    }

    protected UUID insertTransaction(UUID userId, String currency, String amount, String amountHome, String fxRate) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "insert into transactions(id,user_id,kind,amount,currency,category,raw_text,amount_home,fx_rate)"
                        + " values (?,?,'expense',?::numeric,?,'Other','seed',?::numeric,?::numeric)",
                id, userId, amount, currency, amountHome, fxRate);
        return id;
    }

    protected UUID insertInsight(UUID userId) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into insights(id,user_id,advice) values (?,?,'seed advice')", id, userId);
        return id;
    }

    protected long count(String table, UUID userId) {
        String column = table.equals("users") ? "id" : "user_id";
        return jdbc.queryForObject("select count(*) from " + table + " where " + column + " = ?", Long.class, userId);
    }

    /** The token from the last email sent to this address (reset link or similar). */
    protected String lastEmailedToken(String to) {
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        Mockito.verify(emailSender, Mockito.atLeastOnce()).send(Mockito.eq(to), Mockito.anyString(), text.capture());
        Matcher m = Pattern.compile("token=([A-Za-z0-9_-]+)").matcher(text.getValue());
        if (!m.find()) {
            throw new AssertionError("no token in email: " + text.getValue());
        }
        return m.group(1);
    }

    protected static byte[] jpeg(int size) {
        byte[] bytes = new byte[size];
        bytes[0] = (byte) 0xFF;
        bytes[1] = (byte) 0xD8;
        bytes[2] = (byte) 0xFF;
        return bytes;
    }

    protected static final class Map {
        private Map() {
        }

        static java.util.Map<String, Object> of(Object... kv) {
            java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
            for (int i = 0; i < kv.length; i += 2) {
                m.put((String) kv[i], kv[i + 1]);
            }
            return m;
        }
    }
}
