package com.finlog.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** V4 (and then V5) applied on top of a database that already has data (what production looks like on deploy day). */
class MigrationIntegrationTest {

    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @BeforeAll
    static void start() {
        postgres.start();
    }

    @AfterAll
    static void stop() {
        postgres.stop();
    }

    private Flyway flyway(String target) {
        return Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target(target)
                .load();
    }

    @Test
    void existingRowsGetTheirHomeValueAndTheNewTablesAppear() throws Exception {
        flyway("3").migrate();

        UUID user = UUID.randomUUID();
        UUID usd = UUID.randomUUID();
        UUID ngn = UUID.randomUUID();
        try (Connection c = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                Statement s = c.createStatement()) {
            s.execute("insert into users(id,email,password_hash) values ('" + user + "','old@example.com','x')");
            s.execute("insert into profiles(id,user_id) values (gen_random_uuid(),'" + user + "')");
            s.execute("insert into transactions(id,user_id,amount,currency,raw_text) values ('" + ngn + "','" + user + "',1500.50,'NGN','a')");
            s.execute("insert into transactions(id,user_id,amount,currency,raw_text) values ('" + usd + "','" + user + "',20,'USD','b')");
            s.execute("insert into insights(id,user_id,advice) values (gen_random_uuid(),'" + user + "','old advice')");

            assertThat(flyway("4").migrate().migrationsExecuted).isEqualTo(1);

            try (ResultSet r = s.executeQuery("select id, amount, amount_home, fx_rate from transactions order by amount")) {
                int rows = 0;
                while (r.next()) {
                    rows++;
                    assertThat(r.getBigDecimal("amount_home")).isEqualByComparingTo(r.getBigDecimal("amount"));
                    assertThat(r.getBigDecimal("fx_rate")).isEqualByComparingTo("1");
                }
                assertThat(rows).isEqualTo(2);
            }
            try (ResultSet r = s.executeQuery("select avatar_key from profiles")) {
                assertThat(r.next()).isTrue();
                assertThat(r.getString(1)).isNull();
            }
            try (ResultSet r = s.executeQuery("select headline from insights")) {
                assertThat(r.next()).isTrue();
                assertThat(r.getString(1)).isNull();
            }
            // V5 (admin dashboard) on top of the same data: everyone stays a plain, enabled user; entries are "text"
            assertThat(flyway("latest").migrate().migrationsExecuted).isEqualTo(4); // V5 to V8
            try (ResultSet r = s.executeQuery("select role, disabled from users")) {
                assertThat(r.next()).isTrue();
                assertThat(r.getString("role")).isEqualTo("user");
                assertThat(r.getBoolean("disabled")).isFalse();
            }
            try (ResultSet r = s.executeQuery("select count(*) from transactions where via = 'text'")) {
                r.next();
                assertThat(r.getInt(1)).isEqualTo(2);
            }
            // V7: this user joined just now, so they aren't treated as gone quiet
            try (ResultSet r = s.executeQuery("select count(*) from reminder_state")) {
                r.next();
                assertThat(r.getInt(1)).isZero();
            }
            // new columns are NOT NULL from now on, and the settings table cascades with the user
            org.junit.jupiter.api.Assertions.assertThrows(java.sql.SQLException.class, () -> s.execute(
                    "insert into transactions(id,user_id,amount,raw_text) values (gen_random_uuid(),'" + user + "',1,'c')"));
            s.execute("insert into notification_settings(user_id) values ('" + user + "')");
            s.execute("delete from users where id = '" + user + "'");
            try (ResultSet r = s.executeQuery("select count(*) from notification_settings")) {
                r.next();
                assertThat(r.getInt(1)).isZero();
            }
        }
    }

    @Test
    void quietUsersStartPausedAndNewsletterReadersAreQueuedForKit() throws Exception {
        try (Connection c = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                Statement s = c.createStatement()) {
            s.execute("create schema launch");
        }
        java.util.function.Function<String, Flyway> launch = target -> Flyway.configure()
                .dataSource(postgres.getJdbcUrl() + "&currentSchema=launch", postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration").defaultSchema("launch").target(target).load();
        launch.apply("6").migrate();
        try (Connection c = DriverManager.getConnection(
                        postgres.getJdbcUrl() + "&currentSchema=launch", postgres.getUsername(), postgres.getPassword());
                Statement s = c.createStatement()) {
            for (String name : new String[] {"quiet", "active", "new"}) {
                s.execute("insert into users(id,email,created_at) values (gen_random_uuid(),'" + name + "@Example.com',now() - interval '"
                        + (name.equals("new") ? 3 : 90) + " days')");
            }
            s.execute("insert into transactions(id,user_id,amount,amount_home,fx_rate,raw_text,created_at)"
                    + " select gen_random_uuid(),id,1,1,1,'a',now() - interval '20 days' from users where email like 'quiet%'");
            s.execute("insert into transactions(id,user_id,amount,amount_home,fx_rate,raw_text,created_at)"
                    + " select gen_random_uuid(),id,1,1,1,'a',now() - interval '2 days' from users where email like 'active%'");
            s.execute("insert into notification_settings(user_id,email_on,updated_at)"
                    + " select id, email like 'active%', '2026-01-02T00:00:00Z' from users");

            launch.apply("latest").migrate();

            try (ResultSet r = s.executeQuery("select string_agg(u.email, ',') from reminder_state st join users u on u.id = st.user_id"
                    + " where st.paused_at is not null")) {
                r.next();
                assertThat(r.getString(1)).isEqualTo("quiet@Example.com");
            }
            try (ResultSet r = s.executeQuery("select string_agg(email || ' ' || action, ',') from kit_outbox")) {
                r.next();
                assertThat(r.getString(1)).isEqualTo("active@example.com subscribe_app");
            }
            try (ResultSet r = s.executeQuery("select count(*) from notification_settings"
                    + " where newsletter_consent_at = '2026-01-02T00:00:00Z' and newsletter_source = 'app'")) {
                r.next();
                assertThat(r.getInt(1)).isEqualTo(1);
            }
        }
    }
}
