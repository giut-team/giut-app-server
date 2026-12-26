package com.giut.server.auth.service;

import com.giut.server.auth.entity.AppleRefreshToken;
import com.giut.server.auth.repository.AppleRefreshTokenRepository;
import com.giut.server.global.alert.DiscordAlertService;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** 연결이 남은 탈퇴 회원을 세어 알리는 작업. 오전 10시를 기다리지 않도록 예약 메서드를 직접 부른다. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_remaining_social_link;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "app.ai-extraction.jobs.worker-enabled=false", "app.push.worker-enabled=false",
        "logging.level.org.hibernate.SQL=OFF", "logging.level.org.hibernate.orm.jdbc.bind=OFF"
})
class RemainingSocialLinkMonitorTest {

    private static final LocalDateTime TWO_DAYS_AGO = LocalDateTime.now().minusDays(2);

    @Autowired private UserRepository users;
    @Autowired private AppleRefreshTokenRepository tokens;
    @Autowired private RemainingSocialLinkMonitor monitor;
    @MockitoBean private DiscordAlertService discord;

    @Test
    void alertsOnlyMembersStillLinkedADayAfterWithdrawal() {
        member("active", User.OAuthProvider.KAKAO, User.Status.ACTIVE, TWO_DAYS_AGO);
        member("suspended", User.OAuthProvider.KAKAO, User.Status.SUSPENDED, TWO_DAYS_AGO);
        member("just-withdrawn", User.OAuthProvider.KAKAO, User.Status.DELETED, LocalDateTime.now());
        User unlinked = member("unlinked", User.OAuthProvider.KAKAO, User.Status.DELETED, TWO_DAYS_AGO);
        users.markKakaoUnlinked(unlinked.getId(), LocalDateTime.now());
        token(member("apple-active", User.OAuthProvider.APPLE, User.Status.ACTIVE, TWO_DAYS_AGO), "web");
        token(member("apple-just-withdrawn", User.OAuthProvider.APPLE, User.Status.DELETED, LocalDateTime.now()), "web");
        member("apple-revoked", User.OAuthProvider.APPLE, User.Status.DELETED, TWO_DAYS_AGO);

        monitor.alertRemainingLinks();
        verifyNoInteractions(discord);

        member("kakao-1", User.OAuthProvider.KAKAO, User.Status.DELETED, TWO_DAYS_AGO);
        member("kakao-2", User.OAuthProvider.KAKAO, User.Status.DELETED, TWO_DAYS_AGO);
        User webAndApp = member("web-and-app", User.OAuthProvider.APPLE, User.Status.DELETED, TWO_DAYS_AGO);
        token(webAndApp, "web");
        token(webAndApp, "app");

        monitor.alertRemainingLinks();
        verify(discord).sendAlert(anyString(), anyString(), contains("카카오 2명, Apple 1명"));
    }

    private User member(String name, User.OAuthProvider provider, User.Status status, LocalDateTime updatedAt) {
        User user = User.createOAuthUser(name + "@example.com", name, provider, name);
        ReflectionTestUtils.setField(user, "status", status);
        ReflectionTestUtils.setField(user, "updatedAt", updatedAt);
        return users.saveAndFlush(user);
    }

    private void token(User user, String clientId) {
        tokens.saveAndFlush(AppleRefreshToken.create(user, clientId, "encrypted-token"));
    }
}
