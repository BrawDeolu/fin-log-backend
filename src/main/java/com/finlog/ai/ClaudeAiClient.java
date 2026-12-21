package com.finlog.ai;

import com.finlog.config.FinLogProperties;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Component
public class ClaudeAiClient implements AiClient {

    private static final String API_URL = "https://api.anthropic.com/v1/messages";
    private static final String ANTHROPIC_VERSION = "2023-06-01";
    private static final String EXTRACT_TOOL_NAME = "record_transactions";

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
        body.put("max_tokens", 1024);
        body.put("system", extractionSystemPrompt(currency));
        body.putArray("tools").add(extractionTool(categories));
        ObjectNode toolChoice = body.putObject("tool_choice");
        toolChoice.put("type", "tool");
        toolChoice.put("name", EXTRACT_TOOL_NAME);
        ArrayNode messages = body.putArray("messages");
        ObjectNode userMessage = messages.addObject();
        userMessage.put("role", "user");
        userMessage.put("content", text);

        JsonNode response = callAnthropic(body, "AI could not read that entry.", AiCallRecorder.LOG);
        JsonNode toolUse = findToolUse(response, EXTRACT_TOOL_NAME);
        if (toolUse == null) {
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
        body.put("max_tokens", 700);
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
            throw new AiClientException(failureMessage);
        } catch (RestClientException e) {
            recorder.record(feature, model, 0, 0, 0, false, "Could not reach the provider", elapsedMs(started));
            throw new AiClientException(failureMessage);
        }
    }

    private static long elapsedMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }

    private ObjectNode extractionTool(List<String> categories) {
        ObjectNode tool = objectMapper.createObjectNode();
        tool.put("name", EXTRACT_TOOL_NAME);
        tool.put("description", "Record one or more structured financial transactions parsed from casual text.");

        ObjectNode inputSchema = tool.putObject("input_schema");
        inputSchema.put("type", "object");
        inputSchema.putArray("required").add("entries");

        ObjectNode entries = inputSchema.putObject("properties").putObject("entries");
        entries.put("type", "array");
        ObjectNode items = entries.putObject("items");
        items.put("type", "object");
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
                Call record_transactions with the parsed entries.
                """
                .formatted(currency);
    }

    private static JsonNode findToolUse(JsonNode response, String toolName) {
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
