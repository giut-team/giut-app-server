package com.giut.server.global.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "GIUT_MIGRATION_MYSQL_TEST", matches = "true")
class SchemaMigrationMySqlTest {

    @Test
    void v38BackfillsExistingPhotosAndAllowsBothInsertShapes() throws SQLException {
        withDisposableSchema(connection -> {
            execute(connection, """
                    CREATE TABLE portfolio_items (
                        id BIGINT PRIMARY KEY,
                        image_url VARCHAR(2048) NOT NULL
                    )
                    """);
            execute(connection, "INSERT INTO portfolio_items VALUES (1, 'https://example.invalid/old.jpg')");

            applyMigration(connection, "V38__support_multiple_portfolio_images_and_links.sql");

            assertThat(read(connection, """
                    SELECT JSON_UNQUOTE(JSON_EXTRACT(image_urls, '$[0]'))
                    FROM portfolio_items WHERE id = 1
                    """)).isEqualTo("https://example.invalid/old.jpg");
            execute(connection, "INSERT INTO portfolio_items (id, image_url) VALUES (2, 'https://example.invalid/legacy.jpg')");
            assertThat(read(connection, "SELECT JSON_LENGTH(image_urls) FROM portfolio_items WHERE id = 2")).isEqualTo("0");
            execute(connection, """
                    INSERT INTO portfolio_items (id, image_urls, links)
                    VALUES (3, JSON_ARRAY('first', 'second'), JSON_ARRAY('link'))
                    """);
            assertThat(read(connection, """
                    SELECT CONCAT(JSON_LENGTH(image_urls), ':', JSON_LENGTH(links))
                    FROM portfolio_items WHERE id = 3 AND image_url IS NULL
                    """)).isEqualTo("2:1");
        });
    }

    @Test
    void v39GeneratesDeadlinesForExistingRowsAndTracksUpdates() throws SQLException {
        withDisposableSchema(connection -> {
            execute(connection, """
                    CREATE TABLE competitions (
                        id BIGINT PRIMARY KEY,
                        publication_status VARCHAR(30) NOT NULL,
                        category VARCHAR(50) NOT NULL,
                        application_end_at DATETIME(6)
                    )
                    """);
            execute(connection, """
                    INSERT INTO competitions VALUES
                        (1, 'PUBLISHED', 'ETC', NULL),
                        (2, 'PUBLISHED', 'ETC', '2026-12-31 00:00:00')
                    """);

            applyMigration(connection, "V39__add_competition_deadline_sort.sql");

            assertThat(read(connection, """
                    SELECT GROUP_CONCAT(id ORDER BY deadline_sort_at, id DESC) FROM competitions
                    """)).isEqualTo("2,1");
            execute(connection, "UPDATE competitions SET application_end_at = '2026-12-30 00:00:00' WHERE id = 1");
            assertThat(read(connection, """
                    SELECT GROUP_CONCAT(id ORDER BY deadline_sort_at, id DESC) FROM competitions
                    """)).isEqualTo("1,2");
            assertThat(read(connection, """
                    SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'competitions'
                      AND INDEX_NAME IN ('idx_competitions_status_deadline_sort_id',
                                         'idx_competitions_status_category_deadline_sort_id')
                    """)).isEqualTo("2");
        });
    }

    @Test
    void v41KeepsOneAppleTokenPerClientAndBlocksDeletingItsUser() throws SQLException {
        withDisposableSchema(connection -> {
            execute(connection, "CREATE TABLE users (id BIGINT PRIMARY KEY, email VARCHAR(255) NOT NULL)");
            execute(connection, "INSERT INTO users VALUES (1, 'first@example.invalid'), (2, 'second@example.invalid')");

            applyMigration(connection, "V41__create_apple_refresh_tokens.sql");

            assertThat(read(connection, "SELECT COUNT(*) FROM apple_refresh_tokens")).isEqualTo("0");
            assertThat(read(connection, "SELECT GROUP_CONCAT(id, ':', email ORDER BY id) FROM users"))
                    .isEqualTo("1:first@example.invalid,2:second@example.invalid");
            String insertWebToken = """
                    INSERT INTO apple_refresh_tokens (user_id, client_id, encrypted_token, created_at, updated_at)
                    VALUES (1, 'web', 'encrypted', NOW(6), NOW(6))
                    """;
            execute(connection, insertWebToken);
            execute(connection, insertWebToken.replace("'web'", "'app'"));
            assertThatThrownBy(() -> execute(connection, insertWebToken))
                    .isInstanceOf(SQLIntegrityConstraintViolationException.class)
                    .hasMessageContaining("uk_apple_refresh_tokens_user_client");
            assertThatThrownBy(() -> execute(connection, "DELETE FROM users WHERE id = 1"))
                    .isInstanceOf(SQLIntegrityConstraintViolationException.class)
                    .hasMessageContaining("fk_apple_refresh_tokens_user");
            assertThat(read(connection, "SELECT COUNT(*) FROM users WHERE id = 1")).isEqualTo("1");
            assertThat(read(connection, """
                    SELECT GROUP_CONCAT(client_id ORDER BY client_id) FROM apple_refresh_tokens WHERE user_id = 1
                    """)).isEqualTo("app,web");
        });
    }

    @Test
    void v44MovesSocialIdsOfEveryMemberStatusAndRejectsDuplicates() throws SQLException {
        withDisposableSchema(connection -> {
            execute(connection, """
                    CREATE TABLE users (
                        id BIGINT PRIMARY KEY,
                        status VARCHAR(20) NOT NULL,
                        oauth_provider VARCHAR(20),
                        oauth_provider_id VARCHAR(100) UNIQUE
                    )
                    """);
            execute(connection, """
                    INSERT INTO users VALUES
                        (1, 'ACTIVE', 'KAKAO', 'k1'), (2, 'SUSPENDED', 'KAKAO', 'k2'), (3, 'DELETED', 'KAKAO', 'k3'),
                        (4, 'ACTIVE', 'APPLE', 'a4'), (5, 'SUSPENDED', 'APPLE', 'a5'), (6, 'DELETED', 'APPLE', 'a6'),
                        (7, 'ACTIVE', NULL, NULL), (8, 'ACTIVE', NULL, NULL)
                    """);

            applyMigration(connection, "V44__add_users_kakao_apple_id.sql");

            String moved = "1:k1/-,2:k2/-,3:k3/-,4:-/a4,5:-/a5,6:-/a6,7:-/-,8:-/-";
            assertThat(readSocialIds(connection)).isEqualTo(moved);

            // V44를 적용한 뒤 이전 서버가 만든 회원은 기존 컬럼만 채워져 있다.
            execute(connection, """
                    INSERT INTO users (id, status, oauth_provider, oauth_provider_id)
                    VALUES (9, 'ACTIVE', 'KAKAO', 'k9'), (10, 'ACTIVE', 'APPLE', 'a10')
                    """);
            rerunMigration(connection, "V44__add_users_kakao_apple_id.sql");
            assertThat(readSocialIds(connection)).isEqualTo(moved + ",9:k9/-,10:-/a10");

            assertThatThrownBy(() -> execute(connection, "UPDATE users SET kakao_id = 'k1' WHERE id = 7"))
                    .isInstanceOf(SQLIntegrityConstraintViolationException.class)
                    .hasMessageContaining("uk_users_kakao_id");
            assertThatThrownBy(() -> execute(connection, "UPDATE users SET apple_id = 'a4' WHERE id = 7"))
                    .isInstanceOf(SQLIntegrityConstraintViolationException.class)
                    .hasMessageContaining("uk_users_apple_id");
        });
    }

    @Test
    void v45RemovesEveryUniqueIndexOnEmailOnlyAndKeepsOtherUniqueIndexes() throws SQLException {
        withDisposableSchema(connection -> {
            execute(connection, """
                    CREATE TABLE users (
                        id BIGINT PRIMARY KEY,
                        email VARCHAR(255) NOT NULL,
                        university_email VARCHAR(255),
                        kakao_id VARCHAR(100),
                        UNIQUE KEY email (email),
                        UNIQUE KEY `UK6dotkott2kjsp8vw4d0m25fb7` (email),
                        UNIQUE KEY uk_university_email (university_email),
                        UNIQUE KEY uk_users_kakao_id (kakao_id)
                    )
                    """);
            execute(connection, "INSERT INTO users VALUES (1, 'same@example.invalid', 'first@uos.invalid', 'k1')");

            applyMigration(connection, "V45__allow_duplicate_users_email.sql");

            String indexes = "idx_users_email:email:1,PRIMARY:id:0,"
                    + "uk_university_email:university_email:0,uk_users_kakao_id:kakao_id:0";
            assertThat(readIndexes(connection)).isEqualTo(indexes);
            execute(connection, "INSERT INTO users VALUES (2, 'same@example.invalid', 'second@uos.invalid', 'k2')");
            assertThatThrownBy(() -> execute(connection,
                    "INSERT INTO users VALUES (3, 'third@example.invalid', 'first@uos.invalid', 'k3')"))
                    .isInstanceOf(SQLIntegrityConstraintViolationException.class)
                    .hasMessageContaining("uk_university_email");

            applyMigration(connection, "V45__allow_duplicate_users_email.sql");
            assertThat(readIndexes(connection)).isEqualTo(indexes);
            assertThat(read(connection, "SELECT GROUP_CONCAT(id, ':', email ORDER BY id) FROM users"))
                    .isEqualTo("1:same@example.invalid,2:same@example.invalid");
        });
    }

    @Test
    void v45RemovesUniqueIndexWhenEmailIndexAlreadyExists() throws SQLException {
        withDisposableSchema(connection -> {
            execute(connection, """
                    CREATE TABLE users (
                        id BIGINT PRIMARY KEY,
                        email VARCHAR(255) NOT NULL,
                        UNIQUE KEY email (email),
                        KEY idx_users_email (email)
                    )
                    """);

            applyMigration(connection, "V45__allow_duplicate_users_email.sql");

            assertThat(readIndexes(connection)).isEqualTo("idx_users_email:email:1,PRIMARY:id:0");
        });
    }

    @Test
    void v46DeletesLoginSessionsTogetherWithTheirUser() throws SQLException {
        withDisposableSchema(connection -> {
            execute(connection, "CREATE TABLE users (id BIGINT PRIMARY KEY, email VARCHAR(255) NOT NULL)");
            execute(connection, "INSERT INTO users VALUES (1, 'first@example.invalid'), (2, 'second@example.invalid')");

            applyMigration(connection, "V46__create_login_sessions.sql");

            execute(connection, """
                    INSERT INTO login_sessions (user_id, refresh_sequence, rotated_at, expires_at, created_at)
                    VALUES (1, 1, NOW(6), NOW(6), NOW(6)), (1, 1, NOW(6), NOW(6), NOW(6)), (2, 1, NOW(6), NOW(6), NOW(6))
                    """);
            execute(connection, "DELETE FROM users WHERE id = 1");
            assertThat(read(connection, "SELECT GROUP_CONCAT(id) FROM users")).isEqualTo("2");
            assertThat(read(connection, "SELECT GROUP_CONCAT(user_id) FROM login_sessions")).isEqualTo("2");
        });
    }

    /** 인덱스마다 "이름:컬럼:NON_UNIQUE". */
    private String readIndexes(Connection connection) throws SQLException {
        return read(connection, """
                SELECT GROUP_CONCAT(index_name, ':', column_name, ':', non_unique ORDER BY index_name)
                FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'users'
                """);
    }

    private String readSocialIds(Connection connection) throws SQLException {
        return read(connection, """
                SELECT GROUP_CONCAT(id, ':', COALESCE(kakao_id, '-'), '/', COALESCE(apple_id, '-') ORDER BY id) FROM users
                """);
    }

    private void withDisposableSchema(SqlWork work) throws SQLException {
        String schema = "giut_migration_test_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection connection = DriverManager.getConnection(
                "jdbc:mysql://127.0.0.1:33399/?useSSL=false&allowPublicKeyRetrieval=true",
                "root", "giut-local-test")) {
            execute(connection, "CREATE DATABASE " + schema);
            try {
                connection.setCatalog(schema);
                work.run(connection);
            } finally {
                execute(connection, "DROP DATABASE " + schema);
            }
        }
    }

    private void applyMigration(Connection connection, String fileName) {
        ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/manual/" + fileName));
    }

    /** 이미 적용한 파일을 통째로 다시 실행한다. 이미 있는 컬럼을 추가하는 문장은 실패하므로 건너뛰고 나머지 문장을 실행한다. */
    private void rerunMigration(Connection connection, String fileName) {
        new ResourceDatabasePopulator(true, false, "UTF-8", new ClassPathResource("db/manual/" + fileName))
                .populate(connection);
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

    @FunctionalInterface
    private interface SqlWork {
        void run(Connection connection) throws SQLException;
    }
}
