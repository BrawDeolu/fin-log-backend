package com.finlog.insight;

import java.util.Arrays;

/** Headlines are 8 words or fewer and at most 80 characters. */
public final class Headlines {

    static final int MAX_WORDS = 8;
    static final int MAX_CHARS = 80;
    private static final String MARKER = "headline:";

    private Headlines() {
    }

    /** The coach's reply split into its headline (null if it didn't write one) and the advice itself. */
    public record Parsed(String headline, String advice) {
    }

    /** The coach is asked to open with {@code Headline: ...}; this takes that line off the advice. */
    public static Parsed parse(String reply) {
        String text = reply.strip();
        int newline = text.indexOf('\n');
        String first = newline < 0 ? text : text.substring(0, newline);
        String cleaned = first.replace("*", "").strip();
        if (newline > 0 && cleaned.toLowerCase().startsWith(MARKER)) {
            String advice = text.substring(newline + 1).strip();
            String headline = clamp(cleaned.substring(MARKER.length()));
            if (!advice.isEmpty() && !headline.isEmpty()) {
                return new Parsed(headline, advice);
            }
            if (!advice.isEmpty()) {
                return new Parsed(fromAdvice(advice), advice);
            }
        }
        return new Parsed(fromAdvice(text), text);
    }

    /** First sentence of the advice with the markdown stripped, cut to the limits. */
    public static String fromAdvice(String advice) {
        String plain = advice.replaceAll("[*_#>`]", " ").replaceAll("(?m)^\\s*-\\s+", "").strip();
        String firstSentence = plain.split("(?<=[.!?])\\s|\\n", 2)[0];
        return clamp(firstSentence);
    }

    static String clamp(String raw) {
        String[] words = Arrays.stream(raw.strip().split("\\s+")).filter(w -> !w.isEmpty()).toArray(String[]::new);
        String joined = String.join(" ", Arrays.copyOf(words, Math.min(words.length, MAX_WORDS)));
        joined = joined.replaceAll("[.,;:\\s]+$", "");
        if (joined.length() > MAX_CHARS) {
            joined = joined.substring(0, MAX_CHARS).replaceAll("\\s+\\S*$", "");
        }
        return joined;
    }
}
