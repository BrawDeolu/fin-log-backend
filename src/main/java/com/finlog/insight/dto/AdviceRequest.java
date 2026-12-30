package com.finlog.insight.dto;

import jakarta.validation.constraints.Size;

/** The app puts the picked period in front of the question, so the limit leaves room for both. */
public record AdviceRequest(@Size(max = 700) String question) {
}
