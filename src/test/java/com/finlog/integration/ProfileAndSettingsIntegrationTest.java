package com.finlog.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.finlog.ai.AiClientException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

class ProfileAndSettingsIntegrationTest extends IntegrationTestBase {

    // ------------------------------------------------------------------ profile validation

    @Test
    void profileRejectsCharactersAndNumbersTheDatabaseCannotStore() throws Exception {
        Session me = register();

        call(HttpMethod.PUT, "/profile", me, Map.of("currency", "NG\u0000N")).andExpect(status().isBadRequest());
        call(HttpMethod.PUT, "/profile", me, Map.of("currency", "NGN", "displayName", "Ada\u0000"))
                .andExpect(status().isBadRequest());
        call(HttpMethod.PUT, "/profile", me, Map.of("currency", "NGN", "goals", "save\u0000"))
                .andExpect(status().isBadRequest());
        call(HttpMethod.PUT, "/profile", me, Map.of("currency", "NGN", "monthlyIncome", new BigDecimal("1e30")))
                .andExpect(status().isBadRequest());
        call(HttpMethod.PUT, "/profile", me, Map.of("currency", "NGN", "savingsTarget", 2.3333935937780343e+95))
                .andExpect(status().isBadRequest());
        call(HttpMethod.PUT, "/profile", me,
                        Map.of("currency", "NGN", "budgetItems", List.of(Map.of("label", "Re\u0000nt", "amount", 1))))
                .andExpect(status().isBadRequest());
        call(HttpMethod.PUT, "/profile", me,
                        Map.of("currency", "NGN", "budgetItems", List.of(Map.of("label", "Rent", "amount", new BigDecimal("1e30")))))
                .andExpect(status().isBadRequest());

        call(HttpMethod.PUT, "/profile", me,
                        Map.of("currency", "NGN", "displayName", "Ada", "monthlyIncome", 999999999999.99,
                                "budgetItems", List.of(Map.of("label", "Rent", "amount", 1500.5))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("Ada"));
    }

    // ------------------------------------------------------------------ avatar

    @Test
    void avatarCanBeUploadedServedReplacedAndRemoved() throws Exception {
        Session me = register();
        call(HttpMethod.GET, "/profile", me).andExpect(jsonPath("$.avatarUrl").doesNotExist());

        String url = body(raw("/profile/avatar", me, "image/jpeg", jpeg(800)).andExpect(status().isOk()))
                .get("avatarUrl").asString();
        assertThat(url).startsWith("https://api.finlog.test/api/avatars/").endsWith(".jpg");
        String file = url.substring(url.lastIndexOf('/') + 1);

        call(HttpMethod.GET, "/profile", me).andExpect(jsonPath("$.avatarUrl").value(url));
        // public: an <img> tag can't send a Bearer header
        mvc.perform(MockMvcRequestBuilders.get("/avatars/" + file))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_JPEG))
                .andExpect(content().bytes(jpeg(800)));

        String replaced = body(raw("/profile/avatar", me, "image/jpeg", jpeg(900)).andExpect(status().isOk()))
                .get("avatarUrl").asString();
        assertThat(replaced).isNotEqualTo(url);
        mvc.perform(MockMvcRequestBuilders.get("/avatars/" + file)).andExpect(status().isNotFound());

        call(HttpMethod.DELETE, "/profile/avatar", me).andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(true));
        call(HttpMethod.GET, "/profile", me).andExpect(jsonPath("$.avatarUrl").value((Object) null));
        mvc.perform(MockMvcRequestBuilders.get("/avatars/" + replaced.substring(replaced.lastIndexOf('/') + 1)))
                .andExpect(status().isNotFound());
        try (var files = Files.list(AVATAR_DIR)) {
            assertThat(files.filter(p -> p.getFileName().toString().equals(file))).isEmpty();
        }
    }

    @Test
    void avatarMustBeASmallJpeg() throws Exception {
        Session me = register();

        raw("/profile/avatar", me, "image/jpeg", new byte[] {'G', 'I', 'F', '8', '9', 'a', 1, 2}).andExpect(status().isBadRequest());
        raw("/profile/avatar", me, "image/jpeg", jpeg(2 * 1024 * 1024 + 1)).andExpect(status().isPayloadTooLarge());
        raw("/profile/avatar", me, "image/png", jpeg(100)).andExpect(status().isUnsupportedMediaType());
        // a path-like key never reaches the file system: the firewall refuses it, and unknown keys are 404
        mvc.perform(MockMvcRequestBuilders.get("/avatars/..%2F..%2Fetc%2Fpasswd")).andExpect(status().is4xxClientError());
        mvc.perform(MockMvcRequestBuilders.get("/avatars/not-a-real-key.jpg")).andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------ notification settings

    @Test
    void notificationSettingsDefaultThenKeepWhatWasSaved() throws Exception {
        Session me = register();

        call(HttpMethod.GET, "/settings/notifications", me)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.daily.on").value(true))
                .andExpect(jsonPath("$.daily.time").value("20:00"))
                .andExpect(jsonPath("$.budget.at").value(80))
                .andExpect(jsonPath("$.weekly.day").value("Sunday"))
                .andExpect(jsonPath("$.coach.on").value(true))
                .andExpect(jsonPath("$.email.on").value(false));

        call(HttpMethod.PUT, "/settings/notifications", me, Map.of(
                        "daily", Map.of("on", false, "time", "07:30"),
                        "budget", Map.of("on", true, "at", 100),
                        "weekly", Map.of("on", true, "day", "Friday"),
                        "coach", Map.of("on", false),
                        "email", Map.of("on", true)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.budget.at").value(100));

        call(HttpMethod.GET, "/settings/notifications", me)
                .andExpect(jsonPath("$.daily.on").value(false))
                .andExpect(jsonPath("$.daily.time").value("07:30"))
                .andExpect(jsonPath("$.weekly.day").value("Friday"))
                .andExpect(jsonPath("$.email.on").value(true));
        // settings belong to one user
        call(HttpMethod.GET, "/settings/notifications", register()).andExpect(jsonPath("$.daily.time").value("20:00"));
    }

    @Test
    void notificationSettingsRejectBadChoices() throws Exception {
        Session me = register();
        Object ok = Map.of("on", true);

        call(HttpMethod.PUT, "/settings/notifications", me, Map.of("daily", Map.of("on", true, "time", "25:00"),
                        "budget", Map.of("on", true, "at", 80), "weekly", Map.of("on", true, "day", "Sunday"),
                        "coach", ok, "email", ok)).andExpect(status().isBadRequest());
        call(HttpMethod.PUT, "/settings/notifications", me, Map.of("daily", Map.of("on", true, "time", "20:00"),
                        "budget", Map.of("on", true, "at", 70), "weekly", Map.of("on", true, "day", "Sunday"),
                        "coach", ok, "email", ok)).andExpect(status().isBadRequest());
        call(HttpMethod.PUT, "/settings/notifications", me, Map.of("daily", Map.of("on", true, "time", "20:00"),
                        "budget", Map.of("on", true, "at", 80), "weekly", Map.of("on", true, "day", "Someday"),
                        "coach", ok, "email", ok)).andExpect(status().isBadRequest());
        call(HttpMethod.PUT, "/settings/notifications", me, Map.of("daily", Map.of("on", true, "time", "20:00")))
                .andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------------ transactions and insights

    @Test
    void changingACategoryNeedsOneOfTheFourteen() throws Exception {
        Session me = register();
        var tx = insertTransaction(me.userId(), "NGN", "10", "10", "1");

        call(HttpMethod.PATCH, "/transactions/" + tx, me, Map.of("category", "Snacks")).andExpect(status().isBadRequest());
        call(HttpMethod.PATCH, "/transactions/" + tx, me, Map.of()).andExpect(status().isBadRequest());
        call(HttpMethod.PATCH, "/transactions/not-a-uuid", me, Map.of("category", "Health")).andExpect(status().isBadRequest());
        call(HttpMethod.PATCH, "/transactions/" + tx, me, Map.of("category", "Savings & Investment"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("Savings & Investment"));
    }

    @Test
    void badInputToLogAndAdviceStillAnswersInTheContractShape() throws Exception {
        Session me = register();

        call(HttpMethod.POST, "/transactions/log", me, Map.of("text", "x"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.error").isNotEmpty())
                .andExpect(jsonPath("$.entries").doesNotExist());
        call(HttpMethod.POST, "/insights/advice", me, Map.of("question", "q".repeat(501)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.insight").doesNotExist());
    }

    @Test
    void aiFailureOnLogIsAPlainWordsBadRequest() throws Exception {
        Session me = register();
        when(ai.extractTransactions(any(), any(), any())).thenThrow(new AiClientException("AI could not read that entry."));

        call(HttpMethod.POST, "/transactions/log", me, Map.of("text", "spent 500 on beans"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.error").value("AI could not read that entry."));
    }

    @Test
    void adviceIsSavedWithAShortHeadlineAndReturned() throws Exception {
        Session me = register();
        call(HttpMethod.POST, "/insights/advice", me, Map.of())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok").value(false));

        insertTransaction(me.userId(), "NGN", "5000", "5000", "1");
        when(ai.getAdvice(any(), any()))
                .thenReturn("Headline: Transport is eating your whole entire monthly budget now\n\n**Overview**\nYou spent a lot.");

        var result = body(call(HttpMethod.POST, "/insights/advice", me, Map.of("question", "How am I doing?"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true)));
        assertThat(result.get("advice").asString()).startsWith("**Overview**").doesNotContain("Headline:");
        var insight = result.get("insight");
        assertThat(insight.get("headline").asString().split(" ").length).isLessThanOrEqualTo(8);
        assertThat(insight.get("question").asString()).isEqualTo("How am I doing?");
        assertThat(insight.get("id").asString()).isNotBlank();

        call(HttpMethod.GET, "/insights", me)
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(insight.get("id").asString()))
                .andExpect(jsonPath("$[0].headline").value(insight.get("headline").asString()));
    }

    @Test
    void oldAdviceWithoutAHeadlineGetsOneDerivedFromIt() throws Exception {
        Session me = register();
        insertInsight(me.userId());

        call(HttpMethod.GET, "/insights", me).andExpect(jsonPath("$[0].headline").value("seed advice"));
    }

    // ------------------------------------------------------------------ transcribe

    @Test
    void transcribeAnswersPlainlyWhenNoProviderIsConfigured() throws Exception {
        Session me = register();

        raw("/transcribe", me, "audio/webm", new byte[] {1, 2, 3})
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("Voice input isn't available right now."));
        raw("/transcribe", me, "audio/mp4", new byte[] {1, 2, 3}).andExpect(status().isServiceUnavailable());
        raw("/transcribe", me, "audio/webm", new byte[5 * 1024 * 1024 + 1]).andExpect(status().isPayloadTooLarge());
        raw("/transcribe", me, "audio/wav", new byte[] {1, 2, 3}).andExpect(status().isUnsupportedMediaType());
    }
}
