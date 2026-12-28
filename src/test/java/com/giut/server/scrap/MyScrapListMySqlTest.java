package com.giut.server.scrap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import org.springframework.boot.test.context.SpringBootTest;

/** The same HTTP and repository checks on a disposable MySQL 8.4 database. */
@EnabledIfEnvironmentVariable(named = "GIUT_EXTRACTION_MYSQL_TEST", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33397/giut_my_scraps_test?useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "spring.datasource.username=root", "spring.datasource.password=giut-local-test",
        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_SLOW_API_ENABLED=false",
        "DISCORD_PROFILE_REPORT_ENABLED=false", "app.ai-extraction.jobs.worker-enabled=false",
        "app.push.worker-enabled=false", "logging.level.org.hibernate.SQL=OFF"
})
class MyScrapListMySqlTest extends MyScrapListPersistenceTest {
    @Autowired JdbcTemplate jdbc;

    @Test void usesTheDisposableMySqlDatabase() {
        assertThat(jdbc.queryForObject("select database()", String.class)).isEqualTo("giut_my_scraps_test");
        assertThat(jdbc.queryForObject("select version()", String.class)).startsWith("8.4.");
    }
}
