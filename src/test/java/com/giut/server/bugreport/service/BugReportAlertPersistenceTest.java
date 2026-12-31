package com.giut.server.bugreport.service;

import com.giut.server.bugreport.dto.request.CreateBugReportRequest;
import com.giut.server.bugreport.repository.BugReportRepository;
import com.giut.server.global.alert.DiscordWebhookSender;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 커밋 시점이 드러나도록 테스트에 트랜잭션을 걸지 않는다. Discord 전송은 가짜로 바꾼다. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_bug_report_alert;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false", "spring.jpa.show-sql=false",
        "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "DISCORD_ALERT_WEBHOOK_URL=" + BugReportAlertPersistenceTest.WEBHOOK, "DISCORD_SLOW_API_ENABLED=false",
        "APP_ENVIRONMENT=dev",
        "app.ai-extraction.jobs.worker-enabled=false", "app.push.worker-enabled=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class BugReportAlertPersistenceTest {

    static final String WEBHOOK = "https://discord.com/api/webhooks/123456/FAKE_TOKEN";

    @Autowired private BugReportService service;
    @Autowired private BugReportRepository reports;
    @Autowired private UserRepository users;
    @Autowired private PlatformTransactionManager transactionManager;
    @MockitoBean private DiscordWebhookSender sender;
    private User minjae;

    @BeforeEach
    void setUp() {
        minjae = users.saveAndFlush(User.createOAuthUser(
                "minjae@example.invalid", "민재", User.OAuthProvider.KAKAO, "kakao-1"));
    }

    @AfterEach
    void cleanUp() {
        reports.deleteAll();
        users.deleteAll();
    }

    @Test
    void alertsOnceAfterCommitWithoutUserContentAndKeepsReportWhenDiscordFails() {
        when(sender.send(any(), any())).thenReturn(Mono.error(new IllegalStateException("Discord 장애")));

        Long id = new TransactionTemplate(transactionManager).execute(status -> {
            Long reportId = submit();
            verifyNoInteractions(sender);
            return reportId;
        });

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(sender).send(eq(URI.create(WEBHOOK)), content.capture());
        assertThat(content.getValue()).contains("환경: dev", "리포트 번호: " + id, "접수 시각(UTC): ")
                .doesNotContain("앱이 꺼져요", "iPhone", "민재", "minjae");
        assertThat(reports.existsById(id)).isTrue();
    }

    @Test
    void doesNotAlertWhenSubmissionIsRolledBack() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            submit();
            status.setRollbackOnly();
        });

        assertThat(reports.count()).isZero();
        verifyNoInteractions(sender);
    }

    private Long submit() {
        return service.submit(minjae.getId(), new CreateBugReportRequest("앱이 꺼져요", "1.2.0", "iPhone", "채팅방")).id();
    }
}
