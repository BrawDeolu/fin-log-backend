package com.finlog.integration;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Kit's v4 API as documented: creating someone who exists keeps their state, and lists hide the inactive by default. */
final class FakeKit {

    record Subscriber(long id, String state) {
    }

    static final Map<String, Subscriber> SUBSCRIBERS = new ConcurrentHashMap<>();
    /** e.g. {@code POST /v4/tags/7/subscribers a@example.com}. */
    static final List<String> CALLS = new CopyOnWriteArrayList<>();
    /** Answer everything with this status when it isn't 0. */
    static volatile int failWith;

    private static final AtomicLong IDS = new AtomicLong(1000);
    private static final Pattern EMAIL = Pattern.compile("\"email_address\":\"([^\"]+)\"");
    private static final Pattern STATE = Pattern.compile("\"state\":\"([^\"]+)\"");
    private static final HttpServer SERVER;

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
        SERVER.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String path = exchange.getRequestURI().getPath();
            String query = exchange.getRequestURI().getRawQuery();
            Matcher email = EMAIL.matcher(body);
            String who = email.find() ? email.group(1) : "";
            int status = failWith;
            String answer = "{}";
            if (!"kit-test-key".equals(exchange.getRequestHeaders().getFirst("X-Kit-Api-Key"))) {
                status = 401;
            } else if (status == 0) {
                status = 200;
                if (path.endsWith("/unsubscribe")) {
                    long id = Long.parseLong(path.split("/")[3]);
                    SUBSCRIBERS.replaceAll((e, s) -> s.id() == id ? new Subscriber(id, "cancelled") : s);
                    who = path.split("/")[3];
                    status = 204;
                } else if (path.equals("/v4/subscribers") && query != null) {
                    for (String part : query.split("&")) {
                        if (part.startsWith("email_address=")) {
                            who = URLDecoder.decode(part.substring(14), StandardCharsets.UTF_8);
                        }
                    }
                    Subscriber s = SUBSCRIBERS.get(who);
                    boolean shown = s != null && (query.contains("status=all") || s.state().equals("active"));
                    answer = "{\"subscribers\":[" + (shown ? json(s) : "") + "]}";
                } else if (path.equals("/v4/subscribers")) {
                    Matcher state = STATE.matcher(body);
                    String wanted = state.find() ? state.group(1) : "active";
                    answer = "{\"subscriber\":" + json(SUBSCRIBERS.computeIfAbsent(
                            who, e -> new Subscriber(IDS.incrementAndGet(), wanted))) + "}";
                } else if (!SUBSCRIBERS.containsKey(who)) {
                    status = 404;
                }
            }
            CALLS.add(exchange.getRequestMethod() + " " + path + " " + who);
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, status == 204 ? -1 : bytes.length);
            if (status != 204) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        SERVER.start();
    }

    private FakeKit() {
    }

    static String url() {
        return "http://127.0.0.1:" + SERVER.getAddress().getPort();
    }

    static void reset() {
        failWith = 0;
        CALLS.clear();
        SUBSCRIBERS.clear();
    }

    static String stateOf(String email) {
        Subscriber s = SUBSCRIBERS.get(email);
        return s == null ? null : s.state();
    }

    private static String json(Subscriber s) {
        return "{\"id\":" + s.id() + ",\"state\":\"" + s.state() + "\"}";
    }
}
