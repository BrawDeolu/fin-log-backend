package com.finlog.ai;

import com.finlog.config.FinLogProperties;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Slf4j
@Component
public class ClaudeAiClient implements AiClient {

    private static final String API_URL = "https://api.anthropic.com/v1/messages";
    private static final String ANTHROPIC_VERSION = "2023-06-01";
    private static final String EXTRACT_TOOL_NAME = "record_transactions";
    /** The model's thinking counts towards this limit too, so it is far above what the replies need. */
    private static final int MAX_TOKENS = 8000;

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String apiKey;
    private final String model;
    private final AiCallRecorder recorder;

    public ClaudeAiClient(FinLogProperties properties, ObjectMapper objectMapper, AiCallRecorder recorder) {
        this.recorder = recorder;
        this.apiKey = properties.ai().anthropic().apiKey();
        this.model = properties.ai().anthropic().model();
        this.objectMapper = objectMapper;
        this.restClient = RestClient.builder().baseUrl(API_URL).build();
    }

    @Override
    public List<ExtractedTransaction> extractTransactions(String text, String currency, List<String> categories) {
        requireApiKey("AI is not configured. Set ANTHROPIC_API_KEY.");

        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", model);
        body.put("max_tokens", MAX_TOKENS);
        body.put("system", extractionSystemPrompt(currency));
        body.putArray("tools").add(extractionTool(categories));
        ObjectNode toolChoice = body.putObject("tool_choice");
        // Newer models reject a forced tool call, so the system prompt asks for it instead.
        toolChoice.put("type", "auto");
        toolChoice.put("disable_parallel_tool_use", true);
        ArrayNode messages = body.putArray("messages");
        ObjectNode userMessage = messages.addObject();
        userMessage.put("role", "user");
        userMessage.put("content", text);

        JsonNode response = callAnthropic(body, "AI could not read that entry.", AiCallRecorder.LOG);
        JsonNode toolUse = findToolUse(response, EXTRACT_TOOL_NAME);
        String stopReason = response == null ? "" : response.path("stop_reason").asText("");
        // The input is only complete and schema-valid when the model stopped to call the tool.
        if (toolUse == null || !"tool_use".equals(stopReason)) {
            log.warn("AI reply had no usable {} call (stop_reason: {})", EXTRACT_TOOL_NAME, stopReason);
            throw new AiClientException("AI could not read that entry.");
        }

        List<ExtractedTransaction> result = new ArrayList<>();
        for (JsonNode entry : toolUse.path("input").path("entries")) {
            result.add(new ExtractedTransaction(
                    entry.path("kind").asText("expense"),
                    BigDecimal.valueOf(entry.path("amount").asDouble(0)),
                    entry.path("category").asText("Other"),
                    blankToNull(entry.path("merchant").asText(null)),
                    blankToNull(entry.path("note").asText(null)),
                    blankToNull(entry.path("currency").asText(null))));
        }
        return result;
    }

    @Override
    public String getAdvice(String systemPrompt, String userPrompt) {
        requireApiKey("Advice is unavailable right now.");

        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", model);
        body.put("max_tokens", MAX_TOKENS);
        body.put("system", systemPrompt);
        ArrayNode messages = body.putArray("messages");
        ObjectNode userMessage = messages.addObject();
        userMessage.put("role", "user");
        userMessage.put("content", userPrompt);

        JsonNode response = callAnthropic(body, "Advice is unavailable right now.", AiCallRecorder.ADVICE);
        StringBuilder text = new StringBuilder();
        for (JsonNode block : response.path("content")) {
            if ("text".equals(block.path("type").asText())) {
                text.append(block.path("text").asText());
            }
        }
        if (text.isEmpty()) {
            throw new AiClientException("Advice is unavailable right now.");
        }
        return text.toString();
    }

    private void requireApiKey(String message) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new AiClientException(message);
        }
    }

    /** Calls the provider and records the call (counts and outcome only, never the text). */
    private JsonNode callAnthropic(ObjectNode body, String failureMessage, String feature) {
        long started = System.nanoTime();
        try {
            JsonNode response = restClient
                    .post()
                    .header("x-api-key", apiKey)
                    .header("anthropic-version", ANTHROPIC_VERSION)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
            JsonNode usage = response == null ? null : response.path("usage");
            recorder.record(feature, model,
                    usage == null ? 0 : usage.path("input_tokens").asInt(0),
                    usage == null ? 0 : usage.path("output_tokens").asInt(0),
                    0, true, null, elapsedMs(started));
            return response;
        } catch (RestClientResponseException e) {
            recorder.record(feature, model, 0, 0, 0, false,
                    "Provider answered " + e.getStatusCode().value(), elapsedMs(started));
            log.warn("AI provider answered {} for {} with model {}: {}",
                    e.getStatusCode().value(), feature, model, abbreviate(e.getResponseBodyAsString()));
            throw new AiClientException(failureMessage);
        } catch (RestClientException e) {
            recorder.record(feature, model, 0, 0, 0, false, "Could not reach the provider", elapsedMs(started));
            log.warn("Could not reach the AI provider for {}: {}", feature, e.getMessage());
            throw new AiClientException(failureMessage);
        }
    }

    private static String abbreviate(String text) {
        return text.length() <= 500 ? text : text.substring(0, 500) + "...";
    }

    private static long elapsedMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }

    private ObjectNode extractionTool(List<String> categories) {
        ObjectNode tool = objectMapper.createObjectNode();
        tool.put("name", EXTRACT_TOOL_NAME);
        tool.put("description", "Record one or more structured financial transactions parsed from casual text.");
        tool.put("strict", true);

        ObjectNode inputSchema = tool.putObject("input_schema");
        inputSchema.put("type", "object");
        inputSchema.put("additionalProperties", false);
        inputSchema.putArray("required").add("entries");

        ObjectNode entries = inputSchema.putObject("properties").putObject("entries");
        entries.put("type", "array");
        ObjectNode items = entries.putObject("items");
        items.put("type", "object");
        items.put("additionalProperties", false);
        ArrayNode itemRequired = items.putArray("required");
        itemRequired.add("kind");
        itemRequired.add("amount");
        itemRequired.add("category");
        itemRequired.add("merchant");
        itemRequired.add("note");
        itemRequired.add("currency");

        ObjectNode itemProperties = items.putObject("properties");
        ObjectNode kind = itemProperties.putObject("kind");
        kind.put("type", "string");
        ArrayNode kindEnum = kind.putArray("enum");
        kindEnum.add("income");
        kindEnum.add("expense");

        itemProperties.putObject("amount").put("type", "number");

        ObjectNode category = itemProperties.putObject("category");
        category.put("type", "string");
        ArrayNode categoryEnum = category.putArray("enum");
        categories.forEach(categoryEnum::add);

        itemProperties.putObject("currency")
                .put("type", "string")
                .put("description", "ISO 4217 code of the currency this amount is in, e.g. NGN, USD, GBP, EUR.");

        itemProperties.putObject("merchant").put("type", "string");
        itemProperties.putObject("note").put("type", "string");

        return tool;
    }

    private String extractionSystemPrompt(String currency) {
        return """
                You turn casual money talk into structured transactions. The person's main currency is %s.
                Rules:
                - Shorthand: "200k" = 200000, "1.5m" = 1500000, "5 bucks"/"5k" scale accordingly.
                - "credited", "got paid", "received", "salary" => kind "income". Buying/paying/spending => "expense".
                - "bought 500 beans" means spent 500 on beans (food), not 500 units.
                - One message can contain several transactions; return one entry per transaction.
                - currency: the ISO 4217 code of the currency each amount is in ($ = USD, £ = GBP, € = EUR,
                  ₦/naira/N = NGN, "dollars" = USD). If no currency is mentioned, use the main currency %1$s.
                  Never convert amounts; keep the number as the person said it.
                - merchant: short name of shop/person/source, or "" if unknown.
                - note: 2-6 word description of what it was.
                - Pick the closest category from the allowed list. Income always uses "Income".
                Always answer by calling record_transactions exactly once with the parsed entries, never with text.
                If the message contains no transaction, call it with an empty entries list.
                """
                .formatted(currency);
    }

    private static JsonNode findToolUse(JsonNode response, String toolName) {
        if (response == null) {
            return null;
        }
        for (JsonNode block : response.path("content")) {
            if ("tool_use".equals(block.path("type").asText()) && toolName.equals(block.path("name").asText())) {
                return block;
            }
        }
        return null;
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value;
    }
}
