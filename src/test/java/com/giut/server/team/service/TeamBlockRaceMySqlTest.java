package com.giut.server.team.service;

import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.repository.CompetitionRepository;
import com.giut.server.global.exception.ForbiddenException;
import com.giut.server.global.exception.ResourceNotFoundException;
import com.giut.server.notification.repository.NotificationRepository;
import com.giut.server.profile.dto.request.CreateProfileReportRequest;
import com.giut.server.profile.entity.ProfileReport;
import com.giut.server.profile.entity.UserProfile;
import com.giut.server.profile.repository.ProfileReportRepository;
import com.giut.server.profile.repository.UserProfileRepository;
import com.giut.server.profile.service.ProfileReportService;
import com.giut.server.team.dto.request.ApplyTeamRequest;
import com.giut.server.team.entity.Team;
import com.giut.server.team.entity.TeamApplication;
import com.giut.server.team.entity.TeamMember;
import com.giut.server.team.entity.TeamRecruitment;
import com.giut.server.team.repository.TeamApplicationRepository;
import com.giut.server.team.repository.TeamMemberRepository;
import com.giut.server.team.repository.TeamRecruitmentRepository;
import com.giut.server.team.repository.TeamRepository;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserBlockRepository;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.user.service.UserBlockService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 차단이 지원·지원 수락과 동시에 들어올 때를 MySQL의 실제 행 잠금으로 확인한다.
 * 직접 켤 때만 실행한다. 폐기용 스키마이므로 공유 DB를 가리키면 안 된다.
 */
@EnabledIfEnvironmentVariable(named = "GIUT_TEAM_BLOCK_MYSQL_TEST", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33399/giut_team_block_test?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true",
        "spring.datasource.username=root",
        "spring.datasource.password=giut-local-test",
        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false",
        "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "DISCORD_ALERT_WEBHOOK_URL=",
        "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_ENABLED=false",
        "app.ai-extraction.jobs.worker-enabled=false",
        "app.push.worker-enabled=false"
})
class TeamBlockRaceMySqlTest {

    private static final String ROLE_CODE = "BACKEND_DEVELOPER";

    @Autowired TeamService teamService;
    @Autowired UserBlockService blockService;
    @Autowired ProfileReportService reportService;
    @Autowired UserRepository users;
    @Autowired UserBlockRepository blocks;
    @Autowired CompetitionRepository competitions;
    @Autowired TeamRepository teams;
    @Autowired TeamMemberRepository members;
    @Autowired TeamRecruitmentRepository recruitments;
    @Autowired TeamApplicationRepository applications;
    @Autowired NotificationRepository notifications;
    @Autowired UserProfileRepository profiles;
    @Autowired ProfileReportRepository reports;
    @Autowired TransactionTemplate transactions;
    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private Long leaderId;
    private Long applicantId;
    private Long teamId;

    @BeforeEach
    void setUp() {
        User leader = createUser("팀장");
        leaderId = leader.getId();
        applicantId = createUser("지원자").getId();
        teamId = createTeam(leader);
    }

    @AfterEach
    void cleanUp() {
        executor.shutdownNow();
        reports.deleteAll();
        profiles.deleteAll();
        blocks.deleteAll();
        notifications.deleteAll();
        applications.deleteAll();
        members.deleteAll();
        recruitments.deleteAll();
        teams.deleteAll();
        competitions.deleteAll();
        users.deleteAll();
    }

    @Test
    void blockCancelsApplicationThatLockedTheTeamFirst() throws Exception {
        Throwable blockFailure = runWhileOtherWaitsForTeam(this::applyToTeam, this::blockApplicant);

        assertThat(blockFailure).isNull();
        assertThat(blocks.existsBetween(leaderId, applicantId)).isTrue();
        assertThat(applications.findAllByUserIdOrderByAppliedAtDesc(applicantId)).singleElement()
                .satisfies(application ->
                        assertThat(application.getStatus()).isEqualTo(TeamApplication.Status.CANCELED));
    }

    @Test
    void applicationIsRejectedWhenBlockLockedTheTeamFirst() throws Exception {
        Throwable applyFailure = runWhileOtherWaitsForTeam(readCommitted(), this::blockApplicant, this::applyToTeam);

        assertThat(applyFailure).isInstanceOf(ForbiddenException.class);
        assertThat(blocks.existsBetween(leaderId, applicantId)).isTrue();
        assertThat(applications.findAllByUserIdOrderByAppliedAtDesc(applicantId)).isEmpty();
    }

    @Test
    void applicantBecomesMemberWhenApprovalLockedTheTeamFirst() throws Exception {
        Long applicationId = pendingApplication();

        Throwable blockFailure = runWhileOtherWaitsForTeam(() -> approve(applicationId), this::blockApplicant);

        assertThat(blockFailure).isNull();
        assertThat(blocks.existsBetween(leaderId, applicantId)).isTrue();
        assertThat(applications.findById(applicationId).orElseThrow().getStatus())
                .isEqualTo(TeamApplication.Status.APPROVED);
        assertThat(members.existsByTeamIdAndUserIdAndStatus(teamId, applicantId, TeamMember.Status.ACTIVE)).isTrue();
    }

    /** 다시 시도하는 TeamJoinService를 거치지 않아, 교착이 나면 재시도에 가려지지 않고 실패한다. */
    @Test
    void reportWaitsForApprovalThatLockedTheTeamFirstAndSucceeds() throws Exception {
        createPublicProfile(users.findById(applicantId).orElseThrow());
        Long applicationId = pendingApplication();

        Throwable reportFailure = runWhileOtherWaitsForTeam(() -> approve(applicationId), this::reportApplicant);

        assertThat(reportFailure).isNull();
        assertThat(reports.count()).isEqualTo(1);
        assertThat(blocks.existsByBlocker_IdAndBlockedUser_Id(leaderId, applicantId)).isTrue();
        assertThat(applications.findById(applicationId).orElseThrow().getStatus())
                .isEqualTo(TeamApplication.Status.APPROVED);
        assertThat(members.existsByTeamIdAndUserIdAndStatus(teamId, applicantId, TeamMember.Status.ACTIVE)).isTrue();
    }

    @Test
    void approvalIsRejectedWhenBlockLockedTheTeamFirst() throws Exception {
        Long applicationId = pendingApplication();

        Throwable approveFailure = runWhileOtherWaitsForTeam(
                readCommitted(), this::blockApplicant, () -> approve(applicationId));

        assertThat(approveFailure).isInstanceOf(ResourceNotFoundException.class);
        assertThat(applications.findById(applicationId).orElseThrow().getStatus())
                .isEqualTo(TeamApplication.Status.CANCELED);
        assertThat(members.findByTeamIdAndUserId(teamId, applicantId)).isEmpty();
    }

    /** 지원자도 팀장이다. 기다리는 팀은 차단한 사람의 팀(true)이거나 차단당한 사람의 팀(false)이다. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void otherApplicationIsSavedWhileBlockBetweenTwoLeadersWaitsForTheTeam(boolean waitsForBlockersTeam)
            throws Exception {
        Long otherApplicantId = createUser("다른 지원자").getId();
        Long applicantTeamId = createTeam(users.findById(applicantId).orElseThrow());
        Long applicationToLeader = pendingApplication();
        Long applicationToApplicant = pendingApplication(applicantTeamId, leaderId);

        Throwable blockFailure = runWhileOtherWaitsForTeam(
                () -> applyToTeam(otherApplicantId),
                () -> blockService.block(
                        waitsForBlockersTeam ? leaderId : applicantId,
                        waitsForBlockersTeam ? applicantId : leaderId));

        assertThat(blockFailure).isNull();
        assertThat(blocks.existsBetween(leaderId, applicantId)).isTrue();
        assertThat(applications.findAllById(List.of(applicationToLeader, applicationToApplicant)))
                .extracting(TeamApplication::getStatus)
                .containsExactly(TeamApplication.Status.CANCELED, TeamApplication.Status.CANCELED);
        assertThat(applications.findAllByUserIdOrderByAppliedAtDesc(otherApplicantId)).singleElement()
                .satisfies(application ->
                        assertThat(application.getStatus()).isEqualTo(TeamApplication.Status.PENDING));
    }

    /** 두 사람이 모두 지원한 제3자의 팀을 확정하는 중에 차단한다. 확정이 알림을 저장하며 회원 행을 하나씩 잠그는 사이에 차단이 끼어든다. */
    @Test
    void blockAndConfirmationOfUnrelatedTeamBothSucceed() throws Exception {
        LeadersWithUnrelatedTeam given = leadersWithUnrelatedTeam();

        Future<?> block = transactions.execute(status -> {
            teams.findByIdForUpdate(given.unrelatedTeamId()).orElseThrow();
            jdbc.queryForObject("SELECT id FROM users WHERE id = ? FOR SHARE",
                    Long.class, Math.min(leaderId, applicantId));
            Future<?> submitted = executor.submit(this::blockApplicant);
            awaitLockWait("users");
            teamService.confirmParticipation(given.unrelatedLeaderId(), given.unrelatedTeamId());
            return submitted;
        });

        assertThat(failureOf(block)).isNull();
        assertThat(blocks.existsBetween(leaderId, applicantId)).isTrue();
        assertThat(teams.findById(given.unrelatedTeamId()).orElseThrow().getParticipationConfirmedAt()).isNotNull();
        assertThat(applications.findAllById(List.of(given.toBlocker(), given.toBlocked(),
                given.unrelatedFromBlocker(), given.unrelatedFromBlocked())))
                .hasSize(4)
                .extracting(TeamApplication::getStatus)
                .containsOnly(TeamApplication.Status.CANCELED);
    }

    @Test
    void blockDoesNotKeepLocksOnApplicationsToUnrelatedTeam() {
        LeadersWithUnrelatedTeam given = leadersWithUnrelatedTeam();

        List<Long> lockedIds = readCommitted().execute(status -> {
            blockApplicant();
            applications.flush();
            return lockedApplicationIds();
        });

        assertThat(lockedIds)
                .contains(given.toBlocker(), given.toBlocked())
                .doesNotContain(given.unrelatedFromBlocker(), given.unrelatedFromBlocked());
    }

    /**
     * 먼저 팀을 잠근 쪽이 일을 마치기 전에 나중 요청이 팀 잠금을 기다리게 한다.
     * 나중 요청이 기다리기 전에 읽은 데이터로 판단하거나 두 요청이 교착되면 테스트가 실패한다.
     */
    private Throwable runWhileOtherWaitsForTeam(Runnable first, Runnable second) throws Exception {
        return runWhileOtherWaitsForTeam(transactions, first, second);
    }

    private Throwable runWhileOtherWaitsForTeam(TransactionTemplate firstTransaction, Runnable first, Runnable second)
            throws Exception {
        Future<?> waiting = firstTransaction.execute(status -> {
            teams.findByIdForUpdate(teamId).orElseThrow();
            Future<?> submitted = executor.submit(second);
            awaitLockWait("teams");
            first.run();
            assertThat(submitted.isDone()).as("나중 요청이 먼저 온 요청의 커밋을 기다리는지").isFalse();
            return submitted;
        });
        return failureOf(waiting);
    }

    private Throwable failureOf(Future<?> future) throws Exception {
        try {
            future.get(10, TimeUnit.SECONDS);
            return null;
        } catch (ExecutionException exception) {
            return exception.getCause();
        }
    }

    /** 차단은 READ_COMMITTED로 실행된다. 바깥 트랜잭션 안에서 부르면 바깥 격리 수준을 따르므로 똑같이 맞춘다. */
    private TransactionTemplate readCommitted() {
        TransactionTemplate template = new TransactionTemplate(transactions.getTransactionManager());
        template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return template;
    }

    private void awaitLockWait(String table) {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        try {
            while (System.nanoTime() < deadline) {
                try (Connection connection = dataSource.getConnection();
                     PreparedStatement statement = connection.prepareStatement("""
                             SELECT COUNT(*) FROM performance_schema.data_lock_waits waits
                             JOIN performance_schema.data_locks requested
                               ON requested.ENGINE_LOCK_ID = waits.REQUESTING_ENGINE_LOCK_ID
                             WHERE requested.OBJECT_SCHEMA = DATABASE()
                               AND requested.OBJECT_NAME = ?
                             """)) {
                    statement.setString(1, table);
                    try (ResultSet rows = statement.executeQuery()) {
                        rows.next();
                        if (rows.getInt(1) > 0) return;
                    }
                }
                Thread.sleep(25);
            }
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
        throw new AssertionError("MySQL did not report a wait for a lock on " + table);
    }

    /** 행 잠금의 LOCK_DATA는 어느 인덱스든 마지막 값이 지원 id다. */
    private List<Long> lockedApplicationIds() {
        return jdbc.queryForList("""
                SELECT DISTINCT CAST(TRIM(SUBSTRING_INDEX(LOCK_DATA, ',', -1)) AS UNSIGNED)
                FROM performance_schema.data_locks
                WHERE OBJECT_SCHEMA = DATABASE() AND OBJECT_NAME = 'team_applications'
                  AND LOCK_TYPE = 'RECORD' AND LOCK_DATA <> 'supremum pseudo-record'
                """, Long.class);
    }

    /** 차단하는 사람(leaderId)과 차단당하는 사람(applicantId)이 모두 팀장이고, 둘 다 제3자의 팀에도 지원했다. */
    private LeadersWithUnrelatedTeam leadersWithUnrelatedTeam() {
        User unrelatedLeader = createUser("제3자");
        Long unrelatedTeamId = createTeam(unrelatedLeader);
        Long applicantTeamId = createTeam(users.findById(applicantId).orElseThrow());
        Long unrelatedFromBlocker = pendingApplication(unrelatedTeamId, leaderId);
        Long unrelatedFromBlocked = pendingApplication(unrelatedTeamId, applicantId);
        Long toBlocker = pendingApplication();
        Long toBlocked = pendingApplication(applicantTeamId, leaderId);
        // 팀마다 다른 회원의 지원이 많아야 MySQL이 팀이 아니라 회원 인덱스로 찾고, 제3자의 팀에 낸 지원까지 훑는다.
        applications.saveAll(LongStream.rangeClosed(1, 200).boxed()
                .flatMap(offset -> List.of(teamId, applicantTeamId).stream()
                        .map(id -> TeamApplication.create(id, unrelatedLeader.getId() + offset, ROLE_CODE, null)))
                .toList());
        jdbc.execute("ANALYZE TABLE team_applications");
        assertThat(List.of(indexUsedToFindRequests(teamId, applicantId),
                indexUsedToFindRequests(applicantTeamId, leaderId)))
                .as("findAllForUpdate가 고른 인덱스")
                .containsOnly("idx_team_applications_user_id");
        return new LeadersWithUnrelatedTeam(unrelatedLeader.getId(), unrelatedTeamId,
                unrelatedFromBlocker, unrelatedFromBlocked, toBlocker, toBlocked);
    }

    private String indexUsedToFindRequests(Long targetTeamId, Long userId) {
        return (String) jdbc.queryForMap("""
                EXPLAIN FORMAT=TRADITIONAL SELECT * FROM team_applications
                WHERE team_id IN (?) AND user_id = ? AND status = 'PENDING' FOR UPDATE
                """, targetTeamId, userId).get("key");
    }

    private record LeadersWithUnrelatedTeam(
            Long unrelatedLeaderId, Long unrelatedTeamId,
            Long unrelatedFromBlocker, Long unrelatedFromBlocked,
            Long toBlocker, Long toBlocked
    ) {
    }

    private void applyToTeam() {
        applyToTeam(applicantId);
    }

    private void applyToTeam(Long userId) {
        teamService.applyTeam(userId, teamId, new ApplyTeamRequest(ROLE_CODE, null, List.of(), null, List.of()));
    }

    private void blockApplicant() {
        blockService.block(leaderId, applicantId);
    }

    private void reportApplicant() {
        reportService.reportPublicProfile(leaderId, applicantId,
                new CreateProfileReportRequest(ProfileReport.Reason.OTHER, null));
    }

    private void createPublicProfile(User owner) {
        profiles.saveAndFlush(UserProfile.create(owner,
                UserProfile.DepartmentType.COMPUTER_SCIENCE, UserProfile.ActivityStatus.LOOKING_FOR_TEAM,
                (short) 3, null, null, "소개", true, "[\"DEVELOPMENT\"]"));
    }

    private void approve(Long applicationId) {
        teamService.approveApplication(leaderId, teamId, applicationId, ROLE_CODE);
    }

    private Long pendingApplication() {
        return pendingApplication(teamId, applicantId);
    }

    private Long pendingApplication(Long targetTeamId, Long userId) {
        return applications.saveAndFlush(
                TeamApplication.create(targetTeamId, userId, ROLE_CODE, null)).getId();
    }

    private Long createTeam(User owner) {
        Instant now = Instant.now();
        Competition competition = competitions.save(Competition.create(
                "차단 동시성 공모전", Competition.Category.WEB_MOBILE_IT, "주최사", "대학생", "공모전 소개",
                now.minusSeconds(3600), now.plusSeconds(3600),
                Competition.PublicationStatus.PUBLISHED, Competition.VerificationStatus.MANUALLY_VERIFIED, owner));
        Long createdId = teams.save(Team.create(competition, owner, "차단 동시성 팀", null,
                Team.ActivityMode.HYBRID, (short) 4, (short) 1, Team.MeetingPlace.CAMPUS)).getId();
        members.save(TeamMember.createLeader(createdId, owner.getId()));
        recruitments.save(TeamRecruitment.create(createdId, ROLE_CODE, (short) 2));
        return createdId;
    }

    private User createUser(String nickname) {
        return users.save(User.createAdmin(UUID.randomUUID() + "@example.com", "encoded", nickname));
    }
}
