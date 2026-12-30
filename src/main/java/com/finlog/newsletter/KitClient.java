package com.finlog.newsletter;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.MediaType;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/** The Kit v4 calls we use (developers.kit.com). Failures come out as RestClientException. */
@Component
class KitClient {

    record Subscriber(long id, String state) {
    }

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final RestClient http;
    private final KitProperties properties;

    KitClient(KitProperties properties) {
        this.properties = properties;
        JdkClientHttpRequestFactory factory =
                new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(TIMEOUT).build());
        factory.setReadTimeout(TIMEOUT);
        this.http = RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(new BufferingClientHttpRequestFactory(factory))
                .defaultHeader("X-Kit-Api-Key", properties.apiKey() == null ? "" : properties.apiKey())
                .build();
    }

    /** Creates the subscriber in {@code state}. One who exists already keeps the state they have, which is returned. */
    Subscriber upsert(String email, String firstName, String state) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email_address", email);
        body.put("state", state);
        if (firstName != null && !firstName.isBlank()) {
            body.put("first_name", firstName);
        }
        return subscriber(post("/v4/subscribers", body).path("subscriber"));
    }

    void addAppTag(String email) {
        post("/v4/tags/" + properties.appTagId() + "/subscribers", Map.of("email_address", email));
    }

    /** The form has double opt-in on, so Kit emails them a link to confirm. */
    void addToLandingForm(String email) {
        post("/v4/forms/" + properties.landingFormId() + "/subscribers", Map.of("email_address", email));
    }

    /** Kit lists only active subscribers unless asked for all. */
    Optional<Subscriber> find(String email) {
        JsonNode found = http.get()
                .uri(b -> b.path("/v4/subscribers").queryParam("email_address", "{email}").queryParam("status", "all").build(email))
                .retrieve()
                .body(JsonNode.class);
        JsonNode first = found == null ? null : found.path("subscribers").path(0);
        return first == null || first.isMissingNode() ? Optional.empty() : Optional.of(subscriber(first));
    }

    void unsubscribe(long id) {
        http.post().uri("/v4/subscribers/{id}/unsubscribe", id).retrieve().toBodilessEntity();
    }

    private JsonNode post(String path, Map<String, Object> body) {
        JsonNode answer = http.post().uri(path).contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode.class);
        return answer == null ? tools.jackson.databind.node.MissingNode.getInstance() : answer;
    }

    private static Subscriber subscriber(JsonNode node) {
        return new Subscriber(node.path("id").asLong(0), node.path("state").asString(""));
    }
}
