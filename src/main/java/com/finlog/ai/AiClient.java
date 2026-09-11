package com.finlog.ai;

import java.util.List;

public interface AiClient {

    /**
     * @throws AiClientException if the AI is unavailable or misconfigured
     */
    List<ExtractedTransaction> extractTransactions(String text, String currency, List<String> categories);

    /**
     * @throws AiClientException if the AI is unavailable or misconfigured
     */
    String getAdvice(String systemPrompt, String userPrompt);
}
