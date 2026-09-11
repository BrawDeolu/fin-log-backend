package com.finlog.insight.dto;

import jakarta.validation.constraints.Size;

public record AdviceRequest(@Size(max = 500) String question) {
}
