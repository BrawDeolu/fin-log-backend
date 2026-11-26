package com.finlog.install;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationInfoService;
import org.junit.jupiter.api.Test;

class InstallStatusServiceTest {

    private final DataSource dataSource = mock(DataSource.class);
    private final Flyway flyway = mock(Flyway.class);
    private final InstallStatusService service = new InstallStatusService(dataSource, flyway);

    @Test
    void reportsOkWhenDatabaseIsReachable() throws SQLException {
        Connection connection = mock(Connection.class);
        when(connection.isValid(2)).thenReturn(true);
        when(dataSource.getConnection()).thenReturn(connection);
        MigrationInfoService info = mock(MigrationInfoService.class);
        when(info.applied()).thenReturn(new MigrationInfo[3]);
        when(info.pending()).thenReturn(new MigrationInfo[0]);
        when(flyway.info()).thenReturn(info);

        InstallStatusResponse response = service.checkInstall();

        assertThat(response.status()).isEqualTo("ok");
        assertThat(response.databaseConnected()).isTrue();
        assertThat(response.migrationsApplied()).isEqualTo(3);
        assertThat(response.migrationsPending()).isZero();
    }

    @Test
    void reportsDegradedWhenDatabaseIsDown() throws SQLException {
        when(dataSource.getConnection()).thenThrow(new SQLException("connection refused"));

        InstallStatusResponse response = service.checkInstall();

        assertThat(response.status()).isEqualTo("degraded");
        assertThat(response.databaseConnected()).isFalse();
        verifyNoInteractions(flyway);
    }
}
