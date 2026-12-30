package com.finlog.reminder;

import java.util.List;

/** The words of a reminder. {@code key} is stored so the same lines aren't sent twice running. */
record ReminderCopy(String key, String subject, String headline, String body) {

    private static final List<ReminderCopy> NO_STREAK = List.of(
            new ReminderCopy(
                    "zero-a",
                    "A quick log before bed?",
                    "Ten seconds tonight",
                    "type what you spent today the way you'd say it, and FinLog sorts it. Tomorrow you'll have a streak."),
            new ReminderCopy(
                    "zero-b",
                    "Where did today's money go?",
                    "Start a streak tonight",
                    "one entry is all it takes. Even \"nothing spent today\" counts."));

    static final ReminderCopy LAST = new ReminderCopy(
            "last",
            "We're here when you're ready",
            "No pressure",
            "it's been a while. Whenever you want to pick it back up, FinLog is one message away."
                    + " This is the last reminder for now.");

    static ReminderCopy forStreak(int n, String previousKey) {
        if (n == 0) {
            return NO_STREAK.get(NO_STREAK.getFirst().key().equals(previousKey) ? 1 : 0);
        }
        if (n <= 2) {
            return new ReminderCopy(
                    "one", "Day " + (n + 1) + " is waiting", "Keep it going",
                    "you logged yesterday. Do the same today and the habit starts to stick.");
        }
        if (n <= 6) {
            String ends = "Your " + n + "-day streak ends at midnight";
            return new ReminderCopy(
                    "three", ends, ends,
                    "you haven't logged anything today. It takes about ten seconds, and tomorrow you'll be on " + (n + 1) + ".");
        }
        if (n <= 29) {
            return new ReminderCopy(
                    "seven", n + " days and counting", "Don't let " + n + " days slip",
                    "a quick log tonight keeps your streak alive. Spent nothing? Mark it and it still counts.");
        }
        return new ReminderCopy(
                "thirty", "Still " + n + " days strong?", n + " days. Keep it that way.",
                "few people get this far. Ten seconds tonight keeps it going.");
    }
}
