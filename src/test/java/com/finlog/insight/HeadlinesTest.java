package com.finlog.insight;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HeadlinesTest {

    @Test
    void splitsTheHeadlineLineFromTheAdvice() {
        var parsed = Headlines.parse("Headline: Food spending is climbing fast\n\n**Overview**\nYou spent a lot.");

        assertThat(parsed.headline()).isEqualTo("Food spending is climbing fast");
        assertThat(parsed.advice()).isEqualTo("**Overview**\nYou spent a lot.");
    }

    @Test
    void headlineIsCutToEightWords() {
        var parsed = Headlines.parse("Headline: one two three four five six seven eight nine ten\n\nBody");

        assertThat(parsed.headline()).isEqualTo("one two three four five six seven eight");
    }

    @Test
    void withoutAHeadlineLineItIsDerivedFromTheAdvice() {
        var parsed = Headlines.parse("**Overview**\nYou spent more on transport than planned this month.");

        assertThat(parsed.advice()).startsWith("**Overview**");
        assertThat(parsed.headline().split(" ").length).isLessThanOrEqualTo(8);
        assertThat(parsed.headline()).doesNotContain("*");
    }
}
