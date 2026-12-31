package com.giut.server.user.service;

import com.giut.server.global.exception.ConflictException;
import com.giut.server.user.dto.request.UniversityEmailVerifyRequest;
import com.giut.server.user.entity.User;
import com.giut.server.user.entity.User.OAuthProvider;
import com.giut.server.user.exception.AccountLinkAvailableException;
import com.giut.server.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.util.Throwables.getStackTrace;

/**
 * 원문으로 저장된 학교 이메일의 변환을 실제 MySQL의 UNIQUE 제약과 오류 메시지로 확인한다.
 * 직접 켤 때만 실행한다. 폐기용 스키마이므로 공유 DB를 가리키면 안 된다.
 */
@EnabledIfEnvironmentVariable(named = "GIUT_AUTH_MYSQL_TEST", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33399/giut_university_email_backfill_test?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true",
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
class UniversityEmailHashBackfillMySqlTest {

    @Autowired private UniversityEmailHashBackfill backfill;
    @Autowired private UniversityEmailHasher emailHasher;
    @Autowired private UniversityEmailVerificationService service;
    @Autowired private UniversityEmailVerificationCodeStore codeStore;
    @Autowired private UserRepository users;
    @Autowired private JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        users.deleteAll();
    }

    @Test
    void replacesPlainEmailOnceAndKeepsVerifiedAt() {
        Long memberId = memberWithPlainEmail("member", "Kim@uos.ac.kr");
        Long unverifiedId = member("unverified", OAuthProvider.KAKAO);
        Object verifiedAt = row(memberId).get("university_verified_at");

        backfill.afterSingletonsInstantiated();

        assertThat(row(memberId)).containsEntry("university_email", emailHasher.hash("kim@uos.ac.kr"))
                .containsEntry("university_verified_at", verifiedAt);
        assertThat(row(unverifiedId)).containsEntry("university_email", null);

        var converted = rows();
        backfill.afterSingletonsInstantiated();
        assertThat(rows()).as("다시 시작해도 그대로다").isEqualTo(converted);
    }

    @Test
    void sameEmailAsConvertedMemberStopsWithoutChangingAnyoneOrLeakingEmail() {
        memberWithPlainEmail("unrelated", "unrelated@uos.ac.kr");
        // 변환한 뒤 이전 버전으로 되돌린 동안 다른 회원이 같은 이메일로 인증한 상태다.
        memberWithEmailColumn("converted", emailHasher.hash("same@uos.ac.kr"));
        Long duplicatedId = memberWithPlainEmail("second", "Same@uos.ac.kr");
        var before = rows();

        assertThatThrownBy(backfill::afterSingletonsInstantiated)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("userId=" + duplicatedId)
                // 서버가 시작하지 못하면 원인 예외까지 로그에 남는다.
                .satisfies(e -> assertThat(getStackTrace(e)).contains("Caused by").doesNotContainIgnoringCase("@uos.ac.kr"));

        assertThat(rows()).isEqualTo(before);
    }

    @Test
    void convertedEmailCannotBeVerifiedByAnotherAccountEvenWithDifferentCase() {
        memberWithPlainEmail("member", "kim@uos.ac.kr");
        backfill.afterSingletonsInstantiated();
        Long sameProvider = member("same-provider", OAuthProvider.KAKAO);
        Long otherProvider = member("other-provider", OAuthProvider.APPLE);
        var before = rows();

        assertThatThrownBy(() -> verify(sameProvider, "KIM@uos.ac.kr"))
                .isExactlyInstanceOf(ConflictException.class).hasMessage("이미 인증에 사용된 학교 이메일입니다.");
        assertThatThrownBy(() -> verify(otherProvider, "Kim@uos.ac.kr"))
                .isInstanceOf(AccountLinkAvailableException.class);

        assertThat(rows()).isEqualTo(before);
    }

    private Long member(String name, OAuthProvider provider) {
        return users.saveAndFlush(User.createOAuthUser(name + "@example.com", name, provider, name)).getId();
    }

    /** 이전 버전 서버가 저장한 것처럼 원문을 직접 넣는다. */
    private Long memberWithPlainEmail(String name, String universityEmail) {
        return memberWithEmailColumn(name, universityEmail);
    }

    private Long memberWithEmailColumn(String name, String value) {
        Long id = member(name, OAuthProvider.KAKAO);
        jdbc.update("update users set university_email = ?, university_verified_at = '2025-03-02 10:30:15' where id = ?",
                value, id);
        return id;
    }

    private void verify(Long userId, String email) {
        AtomicReference<String> code = new AtomicReference<>();
        codeStore.issue(userId, email, code::set);
        var request = new UniversityEmailVerifyRequest();
        ReflectionTestUtils.setField(request, "universityEmail", email);
        ReflectionTestUtils.setField(request, "code", code.get());
        service.verifyCode(userId, request);
    }

    private Map<String, Object> row(Long id) {
        return jdbc.queryForMap("select university_email, university_verified_at from users where id = ?", id);
    }

    private List<Map<String, Object>> rows() {
        return jdbc.queryForList("select * from users order by id");
    }
}
