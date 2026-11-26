package com.finlog.install;

import java.time.Instant;

public record InstallStatusResponse(
        String status,
        boolean databaseConnected,
        int migrationsApplied,
        int migrationsPending,
        Instant checkedAt) {
}
