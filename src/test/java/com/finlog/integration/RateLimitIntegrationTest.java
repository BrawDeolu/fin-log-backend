package com.finlog.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.finlog.ai.AiClientException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;

class RateLimitIntegrationTest extends IntegrationTestBase {

    /** Each test uses its own address so it doesn't eat into other tests' allowance. */
    private ResultActions signIn(String address, String path, Object body) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.post(path)
                .header("X-Real-IP", address)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)));
    }

    @Test
    void passwordGuessesAreCappedPerAccount() throws Exception {
        Session user = register();
        Object wrong = Map.of("email", user.email(), "password", "wrong-password");
        for (int i = 0; i < 10; i++) {
            assertThat(statusOf(signIn("10.1.0.1", "/auth/login", wrong))).isEqualTo(401);
        }
        // A new address and the right password don't get round the account's limit.
        ResultActions blocked = signIn(
                "10.1.0.2", "/auth/login", Map.of("email", user.email().toUpperCase(), "password", "password123"));
        assertThat(statusOf(blocked)).isEqualTo(429);
        assertThat(blocked.andReturn().getResponse().getHeader("Retry-After")).isNotNull();
        assertThat(body(blocked).get("error").asString()).isNotBlank();
    }

    @Test
    void guessesAreCappedPerAddressAcrossAccountsAndBothSignInRoutes() throws Exception {
        for (int i = 0; i < 50; i++) {
            Object body = Map.of("email", "nobody" + i + "@example.com", "password", "password123");
            assertThat(statusOf(signIn("10.2.0.1", "/auth/login", body))).isEqualTo(401);
        }
        Object code = Map.of("email", "someone@example.com", "code", "123456");
        assertThat(statusOf(signIn("10.2.0.1", "/auth/email-code/verify", code))).isEqualTo(429);
    }

    @Test
    void adviceIsCappedPerPersonAndStopsBeforeTheAiIsCalled() throws Exception {
        Session user = register();
        insertTransaction(user.userId(), "NGN", "500", "500", "1");
        when(ai.getAdvice(any(), any())).thenThrow(new AiClientException("down"));
        Object question = Map.of("question", "How am I doing?");
        for (int i = 0; i < 5; i++) {
            assertThat(statusOf(call(HttpMethod.POST, "/insights/advice", user, question))).isEqualTo(400);
        }
        ResultActions blocked = call(HttpMethod.POST, "/insights/advice", user, question);
        assertThat(statusOf(blocked)).isEqualTo(429);
        JsonNode body = body(blocked);
        assertThat(body.get("ok").asBoolean()).isFalse();
        verify(ai, times(5)).getAdvice(any(), any());

        assertThat(statusOf(call(HttpMethod.POST, "/insights/advice", register(), question))).isEqualTo(400);
    }
}
