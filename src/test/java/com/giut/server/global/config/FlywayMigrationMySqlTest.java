package com.giut.server.global.config;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ContextConsumer;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 실제 application 설정으로 서버가 뜰 때의 Flyway 동작. 새 SQL은 임시 폴더에 두고, 폴더 하나가 배포 버전 하나다. */
@EnabledIfEnvironmentVariable(named = "GIUT_MIGRATION_MYSQL_TEST", matches = "true")
class FlywayMigrationMySqlTest {

    private static final String URL = "jdbc:mysql://127.0.0.1:33399/%s?useSSL=false&allowPublicKeyRetrieval=true";
    private static final String ROOT = "root";
    private static final String PASSWORD = "giut-local-test";
    private static final Path OLD_FILE = Path.of("src/main/resources/db/migration/V1__create_members.sql");
    private static final String USERS = "1:first@example.invalid,2:second@example.invalid";

    private final FlywayProperties configured = readConfiguredFlyway();
    private final int baseline = Integer.parseInt(configured.getBaselineVersion());
    private final Migration addColumn = new Migration(baseline + 1,
            "ALTER TABLE users ADD COLUMN memo VARCHAR(20) NOT NULL DEFAULT 'added';");
    private final Migration createTable = new Migration(baseline + 2, """
            CREATE TABLE notes (id BIGINT AUTO_INCREMENT PRIMARY KEY, body VARCHAR(20) NOT NULL);
            INSERT INTO notes (body) VALUES ('once');
            """);
    private final Migration failsHalfway = new Migration(baseline + 3, """
            ALTER TABLE users ADD COLUMN half_applied INT;
            INSERT INTO table_that_does_not_exist VALUES (1);
            """);

    @TempDir
    private Path releases;

    @Test
    void runsOnlyWhenTheEnvironmentVariableIsSet() throws Exception {
        assertThat(configured.getLocations()).containsExactly("classpath:db/migration");
        Path release = release();
        withExistingDatabase((connection, schema) -> {
            runner(schema, ROOT, release, Map.of())
                    .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(Flyway.class));
            assertThat(readTables(connection)).isEqualTo("users");

            start(schema, ROOT, release, context -> assertThat(context).hasNotFailed().hasSingleBean(Flyway.class));
            assertThat(readTables(connection)).isEqualTo("flyway_schema_history,users");
            assertThat(readHistory(connection)).isEqualTo(baseline + ":BASELINE:1");
            assertThat(readColumns(connection)).isEqualTo("id,email");
            assertThat(readUsers(connection)).isEqualTo(USERS);
        });
    }

    @Test
    void participationMigrationKeepsExistingTeamsUnconfirmedAndSupportsManualRollout() throws Exception {
        Path release = releaseWithActualFile("V49__add_team_participation_confirmed_at.sql");

        for (boolean manuallyApplied : new boolean[]{false, true}) {
            withExistingDatabase((connection, schema) -> {
                execute(connection, "CREATE TABLE teams (id BIGINT PRIMARY KEY)");
                execute(connection, "INSERT INTO teams (id) VALUES (1)");
                if (manuallyApplied) {
                    execute(connection, "ALTER TABLE teams ADD COLUMN participation_confirmed_at DATETIME(6) NULL");
                }

                start(schema, ROOT, release, context -> assertThat(context).hasNotFailed());

                assertThat(read(connection, "SELECT COUNT(*) FROM teams WHERE participation_confirmed_at IS NULL"))
                        .isEqualTo("1");
                assertThat(readHistory(connection)).isEqualTo(baseline + ":BASELINE:1,49:SQL:1");
            });
        }
    }

    @Test
    void pushOnlyMigrationKeepsNotificationsInInboxAndSupportsManualRolloutAndPreviousRelease() throws Exception {
        Path release = releaseWithActualFile("V51__add_notification_push_only.sql");

        for (boolean manuallyApplied : new boolean[]{false, true}) {
            withExistingDatabase((connection, schema) -> {
                execute(connection, "CREATE TABLE notifications (id BIGINT PRIMARY KEY)");
                execute(connection, "INSERT INTO notifications (id) VALUES (1)");
                if (manuallyApplied) {
                    execute(connection, "ALTER TABLE notifications ADD COLUMN push_only BIT(1) NOT NULL DEFAULT b'0'");
                }

                start(schema, ROOT, release, context -> assertThat(context).hasNotFailed());
                // 이전 버전 서버는 push_only를 모른 채 저장한다.
                execute(connection, "INSERT INTO notifications (id) VALUES (2)");

                assertThat(read(connection, "SELECT GROUP_CONCAT(id, ':', push_only + 0 ORDER BY id) FROM notifications"))
                        .isEqualTo("1:0,2:0");
                assertThat(readHistory(connection)).isEqualTo(baseline + ":BASELINE:1,51:SQL:1");
            });
        }
    }

    @Test
    void membersMigrationDropsOnlyTheMembersTable() throws Exception {
        Path release = releaseWithActualFile("V52__drop_members.sql");
        withExistingDatabase((connection, schema) -> {
            execute(connection, "CREATE TABLE members (id BIGINT PRIMARY KEY, email VARCHAR(255) NOT NULL)");
            execute(connection, "INSERT INTO members VALUES (1, 'old@example.invalid')");

            start(schema, ROOT, release, context -> assertThat(context).hasNotFailed());

            assertMembersMigrationApplied(connection);
        });
    }

    /** 서버 맥북처럼 관리자가 테이블을 먼저 지웠고 앱 계정에는 DROP 권한이 없는 DB. */
    @Test
    void membersMigrationWorksWithoutDropPrivilegeWhenTheTableIsAlreadyGone() throws Exception {
        Path release = releaseWithActualFile("V52__drop_members.sql");
        withExistingDatabase((connection, schema) -> withAccountThatCannotDropTables(connection, schema, account -> {
            start(schema, account, release, context -> assertThat(context).hasNotFailed());

            assertMembersMigrationApplied(connection);
        }));
    }

    @Test
    void widenUsersEmailKeepsNotNullAndExistingValuesAndSupportsManualRollout() throws Exception {
        String fileName = "V55__widen_users_email.sql";
        Path release = releaseWithActualFile(fileName);

        for (boolean manuallyApplied : new boolean[]{false, true}) {
            withExistingDatabase((connection, schema) -> {
                execute(connection, "CREATE INDEX idx_users_email ON users (email)");
                if (manuallyApplied) {
                    execute(connection, Files.readString(release.resolve(fileName)));
                }

                start(schema, ROOT, release, context -> assertThat(context).hasNotFailed());

                assertThat(read(connection, """
                        SELECT CONCAT(column_type, ':', is_nullable) FROM information_schema.columns
                        WHERE table_schema = DATABASE() AND table_name = 'users' AND column_name = 'email'
                        """)).isEqualTo("varchar(512):NO");
                assertThat(readUsers(connection)).isEqualTo(USERS);
                assertThat(readHistory(connection)).isEqualTo(baseline + ":BASELINE:1,55:SQL:1");
            });
        }
    }

    @Test
    void activityCodeMigrationSwapsOnlyTheTwoCodesAndDoesNotSwapAgainAfterManualRollout() throws Exception {
        String fileName = "V56__swap_contest_and_competition_codes.sql";
        Path release = releaseWithActualFile(fileName);

        for (boolean manuallyApplied : new boolean[]{false, true}) {
            withExistingDatabase((connection, schema) -> {
                execute(connection, """
                        CREATE TABLE competitions (id BIGINT PRIMARY KEY,
                            activity_type VARCHAR(30) NOT NULL DEFAULT 'COMPETITION')
                        """);
                execute(connection, "INSERT INTO competitions VALUES (1, 'COMPETITION'), (2, 'CONTEST'), (3, 'HACKATHON')");
                if (manuallyApplied) {
                    ScriptUtils.executeSqlScript(connection, new FileSystemResource(release.resolve(fileName)));
                }

                start(schema, ROOT, release, context -> assertThat(context).hasNotFailed());

                assertThat(read(connection, "SELECT GROUP_CONCAT(id, ':', activity_type ORDER BY id) FROM competitions"))
                        .isEqualTo("1:CONTEST,2:COMPETITION,3:HACKATHON");
                assertThat(read(connection, """
                        SELECT CONCAT(column_type, ':', is_nullable, ':', column_default) FROM information_schema.columns
                        WHERE table_schema = DATABASE() AND table_name = 'competitions' AND column_name = 'activity_type'
                        """)).isEqualTo("varchar(30):NO:CONTEST");
                assertThat(readHistory(connection)).isEqualTo(baseline + ":BASELINE:1,56:SQL:1");
            });
        }
    }

    @Test
    void recordsBaselineAndRunsLaterFilesOnce() throws Exception {
        Path release = release(addColumn, createTable);
        withExistingDatabase((connection, schema) -> {
            // 두 번째 실행은 재배포나 재시작이다.
            for (int run = 1; run <= 2; run++) {
                start(schema, ROOT, release, context -> assertThat(context).hasNotFailed());

                assertBothApplied(connection);
                assertThat(read(connection, "SELECT GROUP_CONCAT(id, ':', body) FROM notes")).isEqualTo("1:once");
            }
        });
    }

    @Test
    void rejectsEarlierVersionArrivingLateButPreviousReleaseStillStarts() throws Exception {
        Path previous = release(createTable);
        Path late = release(addColumn, createTable);
        withExistingDatabase((connection, schema) -> {
            start(schema, ROOT, previous, context -> assertThat(context).hasNotFailed());
            String history = "%d:BASELINE:1,%d:SQL:1".formatted(baseline, createTable.version());
            assertThat(readHistory(connection)).isEqualTo(history);

            start(schema, ROOT, late, context -> assertThat(context).hasFailed().getFailure().rootCause()
                    .hasMessageContaining("not applied to database: " + addColumn.version()));
            assertThat(readHistory(connection)).isEqualTo(history);
            assertThat(readColumns(connection)).isEqualTo("id,email");

            start(schema, ROOT, previous, context -> assertThat(context).hasNotFailed());
            assertThat(readHistory(connection)).isEqualTo(history);
        });
    }

    @Test
    void failedSqlStopsTheNewReleaseButPreviousReleaseStillStarts() throws Exception {
        Path previous = release(addColumn, createTable);
        Path broken = release(addColumn, createTable, failsHalfway);
        withExistingDatabase((connection, schema) -> {
            start(schema, ROOT, previous, context -> assertThat(context).hasNotFailed());

            start(schema, ROOT, broken, context -> assertThat(context).hasFailed().getFailure().rootCause()
                    .isInstanceOf(SQLException.class).hasMessageContaining("table_that_does_not_exist"));
            String history = "%d:BASELINE:1,%d:SQL:1,%d:SQL:1,%d:SQL:0".formatted(
                    baseline, addColumn.version(), createTable.version(), failsHalfway.version());
            assertThat(readHistory(connection)).isEqualTo(history);

            start(schema, ROOT, previous, context -> assertThat(context).hasNotFailed());
            assertThat(readHistory(connection)).isEqualTo(history);
            assertThat(readUsers(connection)).isEqualTo(USERS);
        });
    }

    @Test
    void worksWithAnAccountThatCannotDropTables() throws Exception {
        Path release = release(addColumn, createTable);
        withExistingDatabase((connection, schema) -> withAccountThatCannotDropTables(connection, schema, account -> {
            start(schema, account, release, context -> assertThat(context).hasNotFailed());

            assertBothApplied(connection);
        }));
    }

    private void assertMembersMigrationApplied(Connection connection) throws SQLException {
        assertThat(readTables(connection)).isEqualTo("flyway_schema_history,users");
        assertThat(readUsers(connection)).isEqualTo(USERS);
        assertThat(readHistory(connection)).isEqualTo(baseline + ":BASELINE:1,52:SQL:1");
    }

    private void assertBothApplied(Connection connection) throws SQLException {
        assertThat(readHistory(connection)).isEqualTo("%d:BASELINE:1,%d:SQL:1,%d:SQL:1"
                .formatted(baseline, addColumn.version(), createTable.version()));
        assertThat(readColumns(connection)).isEqualTo("id,email,memo");
        assertThat(readUsers(connection)).isEqualTo(USERS);
    }

    /** 예전 V1과 주어진 SQL만 들어 있는 배포 버전의 폴더를 만든다. */
    private Path release(Migration... migrations) throws IOException {
        Path directory = Files.createTempDirectory(releases, "release");
        Files.copy(OLD_FILE, directory.resolve(OLD_FILE.getFileName()));
        for (Migration migration : migrations) {
            Files.writeString(directory.resolve("V" + migration.version() + "__test.sql"), migration.sql());
        }
        return directory;
    }

    /** 예전 V1과 db/migration의 실제 파일 하나가 들어 있는 배포 버전의 폴더를 만든다. */
    private Path releaseWithActualFile(String fileName) throws IOException {
        Path directory = release();
        Files.copy(Path.of("src/main/resources/db/migration", fileName), directory.resolve(fileName));
        return directory;
    }

    private void start(String schema, String account, Path release,
                       ContextConsumer<AssertableApplicationContext> check) {
        runner(schema, account, release, Map.of("SPRING_FLYWAY_ENABLED", "true")).run(check);
    }

    private ApplicationContextRunner runner(String schema, String account, Path release,
                                            Map<String, Object> environmentVariables) {
        return applicationConfig(environmentVariables)
                .withConfiguration(AutoConfigurations.of(FlywayAutoConfiguration.class))
                .withPropertyValues("spring.flyway.url=" + URL.formatted(schema), "spring.flyway.user=" + account,
                        "spring.flyway.password=" + PASSWORD, "spring.flyway.locations=filesystem:" + release);
    }

    /** 테스트용 config/application.properties를 빼고 서버와 같은 설정 파일만 읽는다. */
    private static ApplicationContextRunner applicationConfig(Map<String, Object> environmentVariables) {
        return new ApplicationContextRunner()
                .withPropertyValues("spring.config.location=classpath:/")
                .withInitializer(context -> context.getEnvironment().getPropertySources().replace(
                        StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        new SystemEnvironmentPropertySource(
                                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, environmentVariables)))
                .withInitializer(new ConfigDataApplicationContextInitializer());
    }

    private static FlywayProperties readConfiguredFlyway() {
        AtomicReference<FlywayProperties> properties = new AtomicReference<>();
        applicationConfig(Map.of()).run(context -> properties.set(
                Binder.get(context.getEnvironment()).bindOrCreate("spring.flyway", FlywayProperties.class)));
        return properties.get();
    }

    private void withExistingDatabase(DatabaseWork work) throws Exception {
        String schema = "giut_flyway_test_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection connection = DriverManager.getConnection(URL.formatted(""), ROOT, PASSWORD)) {
            execute(connection, "CREATE DATABASE " + schema);
            try {
                connection.setCatalog(schema);
                execute(connection, "CREATE TABLE users (id BIGINT PRIMARY KEY, email VARCHAR(255) NOT NULL)");
                execute(connection,
                        "INSERT INTO users VALUES (1, 'first@example.invalid'), (2, 'second@example.invalid')");
                work.run(connection, schema);
            } finally {
                execute(connection, "DROP DATABASE " + schema);
            }
        }
    }

    private void withAccountThatCannotDropTables(Connection connection, String schema, AccountWork work)
            throws Exception {
        String account = "giut_" + UUID.randomUUID().toString().substring(0, 8);
        execute(connection, "CREATE USER '" + account + "'@'%' IDENTIFIED BY '" + PASSWORD + "'");
        try {
            execute(connection, "GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON "
                    + schema + ".* TO '" + account + "'@'%'");
            try (Connection limited = DriverManager.getConnection(URL.formatted(schema), account, PASSWORD)) {
                assertThatThrownBy(() -> execute(limited, "DROP TABLE users"))
                        .isInstanceOf(SQLException.class).hasMessageContaining("DROP command denied");
            }
            work.run(account);
        } finally {
            execute(connection, "DROP USER '" + account + "'@'%'");
        }
    }

    /** 실행 기록마다 "번호:종류:성공 여부". */
    private String readHistory(Connection connection) throws SQLException {
        return read(connection, """
                SELECT GROUP_CONCAT(version, ':', type, ':', success ORDER BY installed_rank) FROM flyway_schema_history
                """);
    }

    private String readUsers(Connection connection) throws SQLException {
        return read(connection, "SELECT GROUP_CONCAT(id, ':', email ORDER BY id) FROM users");
    }

    private String readColumns(Connection connection) throws SQLException {
        return read(connection, """
                SELECT GROUP_CONCAT(column_name ORDER BY ordinal_position) FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'users'
                """);
    }

    private String readTables(Connection connection) throws SQLException {
        return read(connection, """
                SELECT GROUP_CONCAT(table_name ORDER BY table_name) FROM information_schema.tables
                WHERE table_schema = DATABASE()
                """);
    }

    private void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }

    private String read(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(sql)) {
            assertThat(rows.next()).isTrue();
            return rows.getString(1);
        }
    }

    private record Migration(int version, String sql) {
    }

    @FunctionalInterface
    private interface DatabaseWork {
        void run(Connection connection, String schema) throws Exception;
    }

    @FunctionalInterface
    private interface AccountWork {
        void run(String account) throws Exception;
    }
}
