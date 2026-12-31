package com.giut.server.user.service;

import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.repository.CompetitionRepository;
import com.giut.server.team.entity.Team;
import com.giut.server.team.entity.TeamMember;
import com.giut.server.team.repository.TeamMemberRepository;
import com.giut.server.team.repository.TeamRepository;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Instant;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;

@EnabledIfEnvironmentVariable(named = "GIUT_AUTH_MYSQL_TEST", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33399/giut_withdraw_deadlock_test?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true",
        "spring.datasource.username=root", "spring.datasource.password=giut-local-test",
        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_EXTRACTION_FAILURE_WEBHOOK_URL=",
        "app.ai-extraction.jobs.worker-enabled=false", "app.push.worker-enabled=false"
})
class UserWithdrawalDeadlockMySqlTest {
    @Autowired UserWithdrawalService service;
    @Autowired jakarta.persistence.EntityManager entityManager;
    @MockitoSpyBean UserRepository users;
    @Autowired CompetitionRepository competitions;
    @Autowired TeamRepository teams;
    @Autowired TeamMemberRepository members;

    @Test
    void crossTeamLeadersWithdrawConcurrentlyAfterDeadlockRetry() throws Exception {
        User a = users.saveAndFlush(User.createOAuthUser("a@example.com", "A", User.OAuthProvider.KAKAO, "a"));
        User b = users.saveAndFlush(User.createOAuthUser("b@example.com", "B", User.OAuthProvider.KAKAO, "b"));
        Competition competition = competitions.saveAndFlush(Competition.create(
                "공모전", Competition.Category.WEB_MOBILE_IT, "주최", "대학생", "소개",
                Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2099-01-01T00:00:00Z"),
                Competition.PublicationStatus.PUBLISHED, Competition.VerificationStatus.MANUALLY_VERIFIED, a));
        Team first = teams.saveAndFlush(Team.create(competition, a, "A팀", null, Team.ActivityMode.ONLINE,
                (short) 4, (short) 1, Team.MeetingPlace.ANYWHERE));
        Team second = teams.saveAndFlush(Team.create(competition, b, "B팀", null, Team.ActivityMode.ONLINE,
                (short) 4, (short) 1, Team.MeetingPlace.ANYWHERE));
        first.closeRecruitment(); second.closeRecruitment(); teams.saveAllAndFlush(java.util.List.of(first, second));
        members.saveAllAndFlush(java.util.List.of(
                TeamMember.createLeader(first.getId(), a.getId()), TeamMember.createMember(first.getId(), b.getId(), "BACKEND"),
                TeamMember.createLeader(second.getId(), b.getId()), TeamMember.createMember(second.getId(), a.getId(), "BACKEND")));

        CyclicBarrier barrier = new CyclicBarrier(2);
        AtomicInteger initialLocks = new AtomicInteger();
        AtomicInteger deadlocks = new AtomicInteger();
        doAnswer(invocation -> {
            Object result;
            try {
                result = java.util.Optional.ofNullable(entityManager.find(
                        User.class, invocation.getArgument(0), jakarta.persistence.LockModeType.PESSIMISTIC_WRITE));
            } catch (jakarta.persistence.PessimisticLockException exception) {
                deadlocks.incrementAndGet();
                throw exception;
            }
            if (initialLocks.incrementAndGet() <= 2) {
                barrier.await(10, TimeUnit.SECONDS);
            }
            return result;
        }).when(users).findByIdForUpdate(anyLong());

        var executor = Executors.newFixedThreadPool(2);
        try {
            var firstResult = executor.submit(() -> service.withdraw(a.getId()));
            var secondResult = executor.submit(() -> service.withdraw(b.getId()));
            firstResult.get(30, TimeUnit.SECONDS);
            secondResult.get(30, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
        assertThat(deadlocks.get()).isGreaterThanOrEqualTo(1);
        assertThat(initialLocks.get()).isGreaterThanOrEqualTo(4);
        assertThat(users.findById(a.getId()).orElseThrow().getStatus()).isEqualTo(User.Status.DELETED);
        assertThat(users.findById(b.getId()).orElseThrow().getStatus()).isEqualTo(User.Status.DELETED);
        assertThat(teams.findById(first.getId()).orElseThrow().getStatus()).isEqualTo(Team.Status.ARCHIVED);
        assertThat(teams.findById(second.getId()).orElseThrow().getStatus()).isEqualTo(Team.Status.ARCHIVED);
    }
}
