package com.giut.server.global.config;

import com.giut.server.GiutServerApplication;
import com.giut.server.bugreport.entity.BugReport;
import com.giut.server.user.entity.User;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import java.util.function.Consumer;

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

    @Test
    void v48ReplacesOnlyOldInterestsAndKeepsNewChoicesWhenRerun() throws SQLException {
        withDisposableSchema(connection -> {
            execute(connection, """
                    CREATE TABLE profile_tags (
                        id BIGINT AUTO_INCREMENT PRIMARY KEY,
                        tag_type VARCHAR(20) NOT NULL,
                        name VARCHAR(80) NOT NULL,
                        normalized_name VARCHAR(80) NOT NULL,
                        created_at DATETIME(6) NOT NULL,
                        UNIQUE KEY uk_profile_tags_type_name (tag_type, normalized_name)
                    )
                    """);
            createTagLinkTable(connection, "user_profile_tags", "user_id");
            createTagLinkTable(connection, "portfolio_item_skill_tags", "portfolio_item_id");
            createTagLinkTable(connection, "profile_role_skill_tags", "role_id");
            // 이름이 같은 SKILL 태그도 종류가 다르므로 지우지 않아야 한다.
            execute(connection, """
                    INSERT INTO profile_tags (id, tag_type, name, normalized_name, created_at) VALUES
                        (1, 'SKILL', 'Python', 'python', NOW(6)), (2, 'SKILL', '데이터', '데이터', NOW(6))
                    """);
            String insertOldInterests = """
                    INSERT INTO profile_tags (tag_type, name, normalized_name, created_at) VALUES
                        ('INTEREST', 'IT/과학', 'it/과학', NOW(6)), ('INTEREST', '데이터', '데이터', NOW(6)),
                        ('INTEREST', '창업', '창업', NOW(6)), ('INTEREST', '환경/ESG', '환경/esg', NOW(6)),
                        ('INTEREST', '문화/예술', '문화/예술', NOW(6))
                    """;
            execute(connection, insertOldInterests);
            // 회원 1은 둘 다, 회원 2는 기술 스택만, 회원 3은 관심 분야만 골랐다.
            execute(connection, "INSERT INTO user_profile_tags VALUES (1, 1, NOW(6)), (2, 1, NOW(6)), (2, 2, NOW(6))");
            linkInterest(connection, "user_profile_tags", 1, "데이터");
            linkInterest(connection, "user_profile_tags", 3, "창업");
            // 포트폴리오와 역할에도 예전 관심 분야를 가리키는 행이 남아 있다.
            execute(connection, "INSERT INTO portfolio_item_skill_tags VALUES (1, 1, NOW(6))");
            execute(connection, "INSERT INTO profile_role_skill_tags VALUES (1, 2, NOW(6))");
            linkInterest(connection, "portfolio_item_skill_tags", 1, "데이터");
            linkInterest(connection, "profile_role_skill_tags", 1, "창업");
            assertThat(readLinkedTags(connection, "portfolio_item_skill_tags")).isEqualTo("SKILL:Python,INTEREST:데이터");
            assertThat(readLinkedTags(connection, "profile_role_skill_tags")).isEqualTo("SKILL:데이터,INTEREST:창업");

            applyMigration(connection, "V48__link_interest_tags_to_competition_categories.sql");

            String skillTags = "1:Python:python:-,2:데이터:데이터:-";
            String skillChoices = "1:Python,2:Python,2:데이터";
            assertThat(readTags(connection, "SKILL")).isEqualTo(skillTags);
            assertThat(readChoices(connection, "SKILL")).isEqualTo(skillChoices);
            assertThat(readChoices(connection, "INTEREST")).isNull();
            assertThat(readLinkedTags(connection, "portfolio_item_skill_tags")).isEqualTo("SKILL:Python");
            assertThat(readLinkedTags(connection, "profile_role_skill_tags")).isEqualTo("SKILL:데이터");
            // V48은 적용한 뒤 바꾸지 않으므로 Competition.Category가 아니라 고정 목록과 비교한다.
            assertThat(Arrays.stream(readTags(connection, "INTEREST").split(","))
                    .map(tag -> tag.substring(tag.indexOf(':') + 1)))
                    .containsExactlyInAnyOrder(
                            "기획/아이디어:기획/아이디어:PLANNING_IDEA",
                            "광고/마케팅:광고/마케팅:ADVERTISING_MARKETING",
                            "AI/데이터:ai/데이터:AI_DATA",
                            "논문/리포트:논문/리포트:PAPER_REPORT",
                            "영상/UCC/사진:영상/ucc/사진:VIDEO_UCC_PHOTO",
                            "디자인/캐릭터/웹툰:디자인/캐릭터/웹툰:DESIGN_CHARACTER_WEBTOON",
                            "웹/모바일/IT:웹/모바일/it:WEB_MOBILE_IT",
                            "게임/소프트웨어:게임/소프트웨어:GAME_SOFTWARE",
                            "과학/공학:과학/공학:SCIENCE_ENGINEERING",
                            "문학/글/시나리오:문학/글/시나리오:LITERATURE_WRITING_SCENARIO",
                            "건축/건설/인테리어:건축/건설/인테리어:ARCHITECTURE_CONSTRUCTION_INTERIOR",
                            "네이밍/슬로건:네이밍/슬로건:NAMING_SLOGAN",
                            "예체능/미술/음악:예체능/미술/음악:ENTERTAINMENT_ART_MUSIC",
                            "기타:기타:ETC");

            // 회원이 새 관심 분야를 고르고 태그 하나의 이름이 바뀐 뒤, 예전 서버가 카테고리 없는 관심 분야를 다시 만들었다.
            linkInterest(connection, "user_profile_tags", 1, "AI/데이터");
            linkInterest(connection, "user_profile_tags", 3, "기타");
            execute(connection, """
                    UPDATE profile_tags SET name = '그 외', normalized_name = '그 외' WHERE competition_category = 'ETC'
                    """);
            String newInterests = readTags(connection, "INTEREST");
            execute(connection, insertOldInterests);
            linkInterest(connection, "user_profile_tags", 3, "창업");
            rerunMigration(connection, "V48__link_interest_tags_to_competition_categories.sql");

            assertThat(readTags(connection, "INTEREST")).isEqualTo(newInterests);
            assertThat(readChoices(connection, "INTEREST")).isEqualTo("1:AI/데이터,3:그 외");
            assertThat(readTags(connection, "SKILL")).isEqualTo(skillTags);
            assertThat(readChoices(connection, "SKILL")).isEqualTo(skillChoices);
        });
    }

    /** 개발 서버는 Flyway가 V50을 적용한 뒤 ddl-auto=update가 엔티티와 테이블을 비교한다. */
    @Test
    void v50StoresBugReportsAndLeavesNothingForHibernateToAdd() throws SQLException {
        withDisposableSchema(connection -> {
            String schema = connection.getCatalog();
            startWithSchemaUpdate(schema, entityManagerFactory -> { });
            execute(connection, "DROP TABLE bug_reports"); // 이 배포 전의 서버 DB
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V50__create_bug_reports.sql"));
            String migrated = readTableDefinition(connection, "bug_reports");

            startWithSchemaUpdate(schema, entityManagerFactory -> {
                Long reportId = entityManagerFactory.callInTransaction(em -> {
                    User reporter = User.createOAuthUser("a@example.invalid", "민재", User.OAuthProvider.KAKAO, "kakao-1");
                    em.persist(reporter);
                    BugReport report = BugReport.create(reporter, "가".repeat(BugReport.MAX_CONTENT_LENGTH), "1.2.0",
                            null, "채팅방", Instant.parse("2026-12-31T00:00:00.123456Z"));
                    em.persist(report);
                    return report.getId();
                });
                entityManagerFactory.runInTransaction(em -> assertThat(em.find(BugReport.class, reportId)).satisfies(report -> {
                    assertThat(report.getReporter().getNickname()).isEqualTo("민재");
                    assertThat(report.getContent()).isEqualTo("가".repeat(BugReport.MAX_CONTENT_LENGTH));
                    assertThat(report.getAppVersion()).isEqualTo("1.2.0");
                    assertThat(report.getDevice()).isNull();
                    assertThat(report.getScreen()).isEqualTo("채팅방");
                    assertThat(report.getStatus()).isEqualTo(BugReport.Status.RECEIVED);
                    assertThat(report.getCreatedAt()).isEqualTo(Instant.parse("2026-12-31T00:00:00.123456Z"));
                }));
            });

            assertThat(readTableDefinition(connection, "bug_reports")).isEqualTo(migrated);
        });
    }

    private void createTagLinkTable(Connection connection, String table, String ownerColumn) throws SQLException {
        execute(connection, """
                CREATE TABLE %1$s (
                    %2$s BIGINT NOT NULL,
                    tag_id BIGINT NOT NULL,
                    created_at DATETIME(6) NOT NULL,
                    PRIMARY KEY (%2$s, tag_id),
                    FOREIGN KEY (tag_id) REFERENCES profile_tags (id)
                )
                """.formatted(table, ownerColumn));
    }

    private void linkInterest(Connection connection, String table, long ownerId, String name) throws SQLException {
        execute(connection, "INSERT INTO " + table + " SELECT " + ownerId + ", id, NOW(6) FROM profile_tags"
                + " WHERE tag_type = 'INTEREST' AND name = '" + name + "'");
    }

    /** 태그마다 "id:이름:normalized_name:카테고리". */
    private String readTags(Connection connection, String tagType) throws SQLException {
        return read(connection, """
                SELECT GROUP_CONCAT(id, ':', name, ':', normalized_name, ':', COALESCE(competition_category, '-')
                                    ORDER BY id)
                FROM profile_tags WHERE tag_type = '%s'
                """.formatted(tagType));
    }

    /** 회원의 선택마다 "회원 id:태그 이름". */
    private String readChoices(Connection connection, String tagType) throws SQLException {
        return read(connection, """
                SELECT GROUP_CONCAT(upt.user_id, ':', pt.name ORDER BY upt.user_id, pt.id)
                FROM user_profile_tags upt JOIN profile_tags pt ON pt.id = upt.tag_id WHERE pt.tag_type = '%s'
                """.formatted(tagType));
    }

    /** 연결된 태그마다 "종류:이름". */
    private String readLinkedTags(Connection connection, String table) throws SQLException {
        return read(connection, """
                SELECT GROUP_CONCAT(pt.tag_type, ':', pt.name ORDER BY pt.id)
                FROM %s link JOIN profile_tags pt ON pt.id = link.tag_id
                """.formatted(table));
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

    /** 서버의 JPA 설정으로 ddl-auto=update를 실행한다. 기본값은 DDL이 실패해도 로그만 남기므로 실패하면 멈추게 한다. */
    private void startWithSchemaUpdate(String schema, Consumer<EntityManagerFactory> work) {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(
                        DataSourceAutoConfiguration.class, HibernateJpaAutoConfiguration.class))
                .withUserConfiguration(AllEntities.class)
                .withPropertyValues(
                        "spring.datasource.url=jdbc:mysql://127.0.0.1:33399/" + schema
                                + "?useSSL=false&allowPublicKeyRetrieval=true",
                        "spring.datasource.username=root", "spring.datasource.password=giut-local-test",
                        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
                        "spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
                        "spring.jpa.hibernate.ddl-auto=update",
                        "spring.jpa.properties.hibernate.hbm2ddl.halt_on_error=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    work.accept(context.getBean(EntityManagerFactory.class));
                });
    }

    /** 컬럼, 인덱스, 외래 키가 모두 들어 있는 정의. 저장한 행 수에 따라 달라지는 AUTO_INCREMENT는 뺀다. */
    private String readTableDefinition(Connection connection, String table) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("SHOW CREATE TABLE " + table)) {
            assertThat(rows.next()).isTrue();
            return rows.getString(2).replaceAll(" AUTO_INCREMENT=\\d+", "");
        }
    }

    @EntityScan(basePackageClasses = GiutServerApplication.class)
    static class AllEntities {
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
