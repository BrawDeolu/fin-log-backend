package com.finlog.transcribe;

import com.finlog.ai.AiCallRecorder;
import com.finlog.config.FinLogProperties;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

/** Speech-to-text through an OpenAI-compatible {@code /audio/transcriptions} API. */
@Slf4j
@Service
public class TranscribeService {

    /** Two minutes of compressed speech is well under this; it stops anyone sending a huge file. */
    public static final int MAX_BYTES = 5 * 1024 * 1024;

    private final RestClient client;
    private final String model;
    private final boolean configured;
    private final AiCallRecorder recorder;

    public TranscribeService(FinLogProperties properties, AiCallRecorder recorder) {
        this.recorder = recorder;
        FinLogProperties.Transcribe config = properties.ai().transcribe();
        this.configured = config != null && config.apiKey() != null && !config.apiKey().isBlank();
        this.model = config == null ? null : config.model();
        if (!configured) {
            log.warn("TRANSCRIBE_API_KEY is not set: POST /transcribe will answer 503 (voice input is off).");
        }
        this.client = configured
                ? RestClient.builder()
                        .baseUrl(config.baseUrl())
                        .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + config.apiKey())
                        .build()
                : null;
    }

    public boolean isConfigured() {
        return configured;
    }

    private static long elapsedMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }

    public Map<String, Object> transcribe(byte[] audio, MediaType type) {
        if (audio.length > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "That recording is too long. Keep it under 2 minutes.");
        }
        if (audio.length == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "I couldn't hear anything. Try again.");
        }
        if (!configured) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Voice input isn't available right now.");
        }

        String extension = "mp4".equals(type.getSubtype()) ? "mp4" : "webm";
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("model", model);
        // Also returns the length of the audio, which the cost estimate needs.
        form.add("response_format", "verbose_json");
        form.add("file", new ByteArrayResource(audio) {
            @Override
            public String getFilename() {
                return "audio." + extension;
            }
        });
        long started = System.nanoTime();
        try {
            Map<?, ?> response = client.post()
                    .uri("/audio/transcriptions")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(form)
                    .retrieve()
                    .body(Map.class);
            Object duration = response == null ? null : response.get("duration");
            recorder.record(AiCallRecorder.TRANSCRIBE, model, 0, 0,
                    duration instanceof Number n ? n.doubleValue() : 0, true, null, elapsedMs(started));
            Object text = response == null ? null : response.get("text");
            if (text == null || text.toString().isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "I couldn't hear anything. Try again.");
            }
            return Map.of("text", text.toString().strip());
        } catch (RestClientException e) {
            recorder.record(AiCallRecorder.TRANSCRIBE, model, 0, 0, 0, false,
                    e instanceof org.springframework.web.client.RestClientResponseException r
                            ? "Provider answered " + r.getStatusCode().value()
                            : "Could not reach the provider",
                    elapsedMs(started));
            log.error("Transcription failed", e);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Voice input isn't available right now.");
        }
    }
}
