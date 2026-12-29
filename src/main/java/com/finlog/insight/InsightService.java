package com.finlog.insight;

import com.finlog.ai.AiClient;
import com.finlog.ai.AiClientException;
import com.finlog.insight.dto.AdviceRequest;
import com.finlog.insight.dto.AdviceResponse;
import com.finlog.insight.dto.InsightResponse;
import com.finlog.profile.Profile;
import com.finlog.profile.ProfileRepository;
import com.finlog.profile.dto.ProfileResponse;
import com.finlog.transaction.Transaction;
import com.finlog.transaction.TransactionService;
import com.finlog.transaction.dto.TransactionResponse;
import com.finlog.user.User;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
public class InsightService {

    private static final int LIST_LIMIT = 30;

    private static final String ADVICE_SYSTEM_PROMPT =
            """
            You are FinLog's financial coach. You get a user's profile and recent transactions as JSON.
            Give practical, specific, warm advice. Use short paragraphs and a few "- " bullets. You may use a short bold **Heading** line to separate sections.
            Reference real numbers, their monthly budget and their stated goals where relevant. Keep it under 220 words. No disclaimers, no generic filler.
            Every number you mention must come from Facts. Never add up, average or work out a figure from the entries yourself.
            Use the entries only to mention a specific purchase as an example.
            If a number you would like to use is not in Facts, say it in words without a figure.
            Start your reply with one line in exactly this form: "Headline: <8 words or fewer that sum up the advice>".
            Then a blank line, then the advice.
            """;

    private final InsightRepository insightRepository;
    private final TransactionService transactionService;
    private final ProfileRepository profileRepository;
    private final CoachFactsService coachFactsService;
    private final AiClient aiClient;
    private final ObjectMapper objectMapper;

    @Transactional(readOnly = true)
    public List<InsightResponse> list(User user) {
        return insightRepository
                .findByUserIdOrderByCreatedAtDesc(user.getId(), PageRequest.of(0, LIST_LIMIT))
                .stream()
                .map(InsightResponse::from)
                .toList();
    }

    @Transactional
    public void delete(User user, UUID id) {
        Insight insight = insightRepository
                .findByIdAndUserId(id, user.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Insight not found"));
        insightRepository.delete(insight);
    }

    @Transactional
    public AdviceResponse getAdvice(User user, AdviceRequest request) {
        List<Transaction> transactions = transactionService.recentForAdvice(user);
        if (transactions.isEmpty()) {
            return AdviceResponse.failure("Log a few entries first and I'll have something to say.");
        }

        // Serialize DTOs, not entities: entities carry a lazy User (incl. password hash) that must not reach the prompt.
        Profile profile = profileRepository.findByUserId(user.getId()).orElse(null);
        CoachFacts facts = coachFactsService.forUser(user.getId(), profile);
        List<TransactionResponse> transactionData =
                transactions.stream().map(TransactionResponse::from).toList();
        String question = request.question() == null ? "" : request.question().trim();
        String userPrompt = "Facts (computed by FinLog, already correct):\n"
                + toJson(facts)
                + "\n\nProfile:\n"
                + toJson(profile == null ? null : ProfileResponse.from(profile))
                + "\n\nRecent entries (latest " + transactions.size() + ", for examples only):\n"
                + toJson(transactionData)
                + "\n\n"
                + (question.isEmpty() ? "Give me an overview and 3 things to improve." : question);

        String advice;
        try {
            advice = aiClient.getAdvice(ADVICE_SYSTEM_PROMPT, userPrompt);
        } catch (AiClientException e) {
            return AdviceResponse.failure(e.getMessage());
        }

        Headlines.Parsed parsed = Headlines.parse(advice);
        Insight insight = new Insight();
        insight.setUser(user);
        insight.setQuestion(question.isEmpty() ? null : question);
        insight.setAdvice(parsed.advice());
        insight.setHeadline(parsed.headline());
        insight = insightRepository.save(insight);

        return AdviceResponse.success(parsed.advice(), InsightResponse.from(insight));
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException e) {
            // Advice written without the facts would be wrong, so don't ask for it.
            throw new IllegalStateException("Could not write the coach's prompt", e);
        }
    }
}
