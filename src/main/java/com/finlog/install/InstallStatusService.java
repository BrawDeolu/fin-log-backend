package com.finlog.install;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import javax.sql.DataSource;
import lombok.RequiredArgsConstructor;
import org.flywaydb.core.Flyway;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class InstallStatusService {

    private final DataSource dataSource;
    private final Flyway flyway;

    public InstallStatusResponse checkInstall() {
        boolean databaseConnected = isDatabaseReachable();
        int applied = 0;
        int pending = 0;
        if (databaseConnected) {
            var info = flyway.info();
            applied = info.applied().length;
            pending = info.pending().length;
        }
        return new InstallStatusResponse(
                databaseConnected ? "ok" : "degraded",
                databaseConnected,
                applied,
                pending,
                Instant.now());
    }

    private boolean isDatabaseReachable() {
        try (Connection connection = dataSource.getConnection()) {
            return connection.isValid(2);
        } catch (SQLException e) {
            return false;
        }
    }
}
