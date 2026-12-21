package com.finlog.tracking;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/** The body of {@code POST /events}. */
public record EventBatch(
        @NotNull @Pattern(regexp = "^[A-Za-z0-9]{8,40}$") String visitorId,
        @NotNull @Pattern(regexp = "landing|app") String source,
        @Valid Context context,
        @NotEmpty List<@NotNull @Valid Item> events) {

    public record Context(
            @Size(max = 255) String referrer,
            @Size(max = 100) String utmSource,
            @Size(max = 100) String utmMedium,
            @Size(max = 100) String utmCampaign,
            @Pattern(regexp = "mobile|tablet|desktop") String device,
            Boolean standalone) {
    }

    public record Item(
            @NotNull @Pattern(regexp = "page_view|click|install|app_open|first_open|signup|onboarding_step") String type,
            @Size(max = 80) String name,
            @NotNull @Size(max = 200) String path,
            /** ISO 8601 date-time. A string on purpose: a number would otherwise be read as an epoch time. */
            @NotNull String at) {
    }
}
