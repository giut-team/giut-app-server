package com.giut.server.user.service;

import com.giut.server.user.entity.User;
import com.giut.server.user.entity.User.OAuthProvider;
import com.giut.server.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 원문으로 저장된 가입 이메일의 변환을 실제 MySQL의 컬럼 길이와 문자 비교로 확인한다.
 * 직접 켤 때만 실행한다. 폐기용 스키마이므로 공유 DB를 가리키면 안 된다.
 */
@EnabledIfEnvironmentVariable(named = "GIUT_AUTH_MYSQL_TEST", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33399/giut_user_email_backfill_test?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true",
        "spring.datasource.username=root", "spring.datasource.password=giut-local-test",
        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_SLOW_API_ENABLED=false",
        "DISCORD_PROFILE_REPORT_ENABLED=false",
        "app.ai-extraction.jobs.worker-enabled=false", "app.push.worker-enabled=false"
})
class UserEmailEncryptionBackfillMySqlTest {

    /** 이메일의 최대 길이인 254자. */
    private static final String LONGEST_EMAIL = "a".repeat(242) + "@example.com";

    @Autowired private UserEmailEncryptionBackfill backfill;
    @Autowired private UserEmailEncryptor emailEncryptor;
    @Autowired private UserRepository users;
    @Autowired private JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        users.deleteAll();
    }

    @Test
    void encryptsOnlyMembersWithPlainEmailOnce() {
        Long kakaoId = member("Kim@example.com", OAuthProvider.KAKAO);
        Long appleId = member(LONGEST_EMAIL, OAuthProvider.APPLE);
        Long adminId = users.saveAndFlush(User.createAdmin("admin@example.com", "hash", "관리자")).getId();
        Long withdrawnId = withdrawnMember();
        var before = rows();

        backfill.afterSingletonsInstantiated();

        assertThat(List.of(email(kakaoId), email(appleId))).noneMatch(email -> email.contains("@"));
        assertThat(emailEncryptor.decrypt(email(kakaoId))).isEqualTo("Kim@example.com");
        assertThat(emailEncryptor.decrypt(email(appleId))).isEqualTo(LONGEST_EMAIL);
        assertThat(email(adminId)).isEqualTo("admin@example.com");
        assertThat(email(withdrawnId)).isEqualTo("withdrawn-" + withdrawnId);

        var converted = rows();
        backfill.afterSingletonsInstantiated();
        assertThat(rows()).as("다시 시작해도 그대로다").isEqualTo(converted);

        before.forEach(row -> row.remove("email"));
        converted.forEach(row -> row.remove("email"));
        assertThat(converted).as("이메일 말고는 바뀌지 않는다").isEqualTo(before);
    }

    /** 이전 버전 서버가 저장한 것처럼 원문을 넣는다. */
    private Long member(String email, OAuthProvider provider) {
        return users.saveAndFlush(User.createOAuthUser(email, "회원", provider, "social-" + provider)).getId();
    }

    private Long withdrawnMember() {
        User member = users.saveAndFlush(
                User.createOAuthUser("withdrawn@example.com", "회원", OAuthProvider.KAKAO, "social-withdrawn"));
        member.erasePersonalInfo();
        return users.saveAndFlush(member).getId();
    }

    private String email(Long id) {
        return jdbc.queryForObject("select email from users where id = ?", String.class, id);
    }

    private List<Map<String, Object>> rows() {
        return jdbc.queryForList("select * from users order by id");
    }
}
