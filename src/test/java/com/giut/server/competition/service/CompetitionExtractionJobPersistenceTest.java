package com.giut.server.competition.service;

import com.giut.server.auth.security.JwtProvider;
import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.entity.CompetitionExtractionJob;
import com.giut.server.competition.entity.CompetitionExtractionJob.Status;
import com.giut.server.competition.event.CompetitionExtractionFailedEvent;
import com.giut.server.competition.repository.CompetitionExtractionJobRepository;
import com.giut.server.competition.repository.CompetitionExtractionJobSubscriptionRepository;
import com.giut.server.competition.repository.CompetitionRepository;
import com.giut.server.competition.repository.CompetitionUrlRepository;
import com.giut.server.competition.repository.CompetitionVerificationLogRepository;
import com.giut.server.competition.service.CompetitionExtractionJobStore.ClaimedJob;
import com.giut.server.competition.util.CompetitionUrlNormalizer;
import com.giut.server.competition.util.PublicCompetitionSource;
import com.giut.server.global.exception.ConflictException;
import com.giut.server.notification.entity.Notification;
import com.giut.server.notification.entity.PushDelivery;
import com.giut.server.notification.entity.PushDevice;
import com.giut.server.notification.repository.NotificationRepository;
import com.giut.server.notification.repository.PushDeliveryRepository;
import com.giut.server.notification.repository.PushDeviceRepository;
import com.giut.server.notification.service.NotificationService;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * H2(MySQL 모드)·실제 Spring Security/JWT·MockMvc·commit된 상태로 비동기 추출 계약을 검증한다.
 * H2의 행 잠금은 MySQL InnoDB SKIP LOCKED 동작을 보장하지 않으므로 동시 선점은 CompetitionExtractionJobMySqlTest가 검증한다.
 */
@RecordApplicationEvents
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_extraction_jobs;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "logging.level.org.hibernate.SQL=OFF", "logging.level.org.hibernate.orm.jdbc.bind=OFF",
        "app.ai-extraction.jobs.worker-enabled=false",
        "app.push.worker-enabled=false",
        "app.ai-extraction.jobs.max-active-per-user=2",
        "app.ai-extraction.jobs.max-requests-per-user-per-hour=4",
        "app.ai-extraction.jobs.max-active-total=3"
})
class CompetitionExtractionJobPersistenceTest {
    private static final String EXTRACTIONS = "/api/competitions/extractions";
    private static final String ADMIN = "/api/admin/competitions";
    private static final String FAILURES = "/api/admin/competitions/extraction-failures";
    private static final String SOURCE = "https://example.com/contest";

    @Autowired private WebApplicationContext context;
    @Autowired private JwtProvider jwt;
    @Autowired private UserRepository users;
    @Autowired private CompetitionRepository competitions;
    @Autowired private CompetitionUrlRepository urls;
    @Autowired private CompetitionVerificationLogRepository logs;
    @Autowired private CompetitionExtractionJobRepository jobs;
    @Autowired private CompetitionExtractionJobSubscriptionRepository subscriptions;
    @Autowired private CompetitionExtractionJobStore store;
    @MockitoSpyBean private CompetitionService competitionService;
    @Autowired private CompetitionExtractionWorker worker;
    @Autowired private ApplicationEvents events;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private CompetitionUrlNormalizer normalizer;
    @Autowired private DataSource dataSource;
    @Autowired private TransactionTemplate transactions;
    @MockitoBean private PublicCompetitionSource publicSource;
    @MockitoBean private AiCompetitionExtractClient extractor;
    @MockitoSpyBean private NotificationService notificationService;
    @Autowired private NotificationRepository notifications;
    @Autowired private PushDeliveryRepository deliveries;
    @Autowired private PushDeviceRepository devices;

    private MockMvc mvc;
    private User admin;
    private User member;
    private User other;
    private User third;
    private User unverified;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        admin = users.saveAndFlush(User.createAdmin("extract-admin@example.com", "hash", "관리자"));
        member = verified("extract-member", "extract-member@uos.ac.kr");
        other = verified("extract-other", "extract-other@uos.ac.kr");
        third = verified("extract-third", "extract-third@uos.ac.kr");
        unverified = users.saveAndFlush(User.createOAuthUser("extract-unverified@example.com", "미인증",
                User.OAuthProvider.KAKAO, "extract-unverified"));
        when(extractor.isConfigured()).thenReturn(true);
    }

    @AfterEach
    void cleanUp() {
        deliveries.deleteAll();
        devices.deleteAll();
        notifications.deleteAll();
        jobs.deleteAll();
        logs.deleteAll();
        urls.deleteAll();
        competitions.deleteAll();
        users.deleteAll();
    }

    @Test
    void completeExtractionAutomaticallySubmitsEvenBeforeOwnerReadsResult() throws Exception {
        AtomicReference<Boolean> transactionActive = new AtomicReference<>();
        CountDownLatch inAi = new CountDownLatch(1);
        CountDownLatch finishAi = new CountDownLatch(1);
        HikariDataSource hikari = dataSource.unwrap(HikariDataSource.class);
        when(extractor.extract(eq(SOURCE), any(Duration.class))).thenAnswer(invocation -> {
            transactionActive.set(TransactionSynchronizationManager.isActualTransactionActive());
            inAi.countDown();
            assertThat(finishAi.await(10, TimeUnit.SECONDS)).isTrue();
            return extraction(LocalDate.of(2099, 1, 2));
        });

        MvcResult accepted = mvc.perform(json(post(EXTRACTIONS), member, "{\"url\":\"  " + SOURCE + "  \"}"))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.sourceUrl").value(SOURCE))
                .andExpect(jsonPath("$.attemptCount").value(0))
                .andExpect(jsonPath("$.result").doesNotExist())
                .andReturn();
        long jobId = objectMapper.readTree(accepted.getResponse().getContentAsString()).get("jobId").asLong();
        assertThat(accepted.getResponse().getHeader("Location")).isEqualTo(EXTRACTIONS + "/" + jobId);
        // 응답 시점에 이미 commit돼 다른 트랜잭션(리포지토리 호출)에서 보인다.
        assertThat(jobs.findById(jobId)).get().extracting(CompetitionExtractionJob::getStatus).isEqualTo(Status.PENDING);
        verify(extractor, never()).extract(anyString(), any(Duration.class));

        mvc.perform(as(get(EXTRACTIONS + "/" + jobId), member))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"));

        assertThat(worker.pollOnce()).isEqualTo(1);
        assertThat(inAi.await(10, TimeUnit.SECONDS)).isTrue();
        // AI 호출 중: 트랜잭션·DB 커넥션을 잡고 있지 않고, RUNNING 선점은 이미 commit돼 있다.
        assertThat(transactionActive.get()).isFalse();
        assertThat(hikari.getHikariPoolMXBean().getActiveConnections()).isZero();
        assertThat(jobs.findById(jobId).orElseThrow().getStatus()).isEqualTo(Status.RUNNING);
        mvc.perform(as(get(EXTRACTIONS + "/" + jobId), member))
                .andExpect(jsonPath("$.status").value("RUNNING")).andExpect(jsonPath("$.attemptCount").value(1));
        assertThat(worker.pollOnce()).isZero();
        finishAi.countDown();
        awaitTerminal(jobId);
        assertThat(competitions.count()).isEqualTo(1); // 조회를 한 번도 하지 않아도 제출이 commit됐다.
        // 접수 시 1회 + 실행 직전 DNS 재확인 1회.
        verify(publicSource, times(2)).requirePublicAddress(SOURCE);

        mvc.perform(as(get(EXTRACTIONS + "/" + jobId), member))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.attemptCount").value(1))
                .andExpect(jsonPath("$.completedAt").isNotEmpty())
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.result.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.result.sourceUrl").value(SOURCE))
                .andExpect(jsonPath("$.result.draft.category").value("WEB_MOBILE_IT"))
                .andExpect(jsonPath("$.result.draft.applicationStartAt").value("2098-12-31T15:00:00Z"))
                .andExpect(jsonPath("$.result.draft.applicationEndAt").value("2099-01-02T14:59:59Z"))
                .andExpect(jsonPath("$.result.draft.urls[0].primary").value(true));

        // IDOR: 다른 회원은 존재 여부도 알 수 없다.
        mvc.perform(as(get(EXTRACTIONS + "/" + jobId), other))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(404));
        mvc.perform(as(get(EXTRACTIONS + "/" + (jobId + 999)), member)).andExpect(status().isNotFound());
        mvc.perform(as(get(EXTRACTIONS + "/abc"), member)).andExpect(status().isBadRequest());

        // 별도 POST /submissions나 GET 없이 이미 커밋됐다. 검토 전에는 공개되지 않는다.
        Competition submitted = competitions.findAll().getFirst();
        // 기존 서버의 AI 원문 디코더도 새 메타데이터를 무시하고 공모전 정보를 읽을 수 있다.
        assertThat(objectMapper.readValue(jobs.findById(jobId).orElseThrow().getResultJson(),
                AiCompetitionExtractClient.Extraction.class).title()).isEqualTo("학생 공모전");
        assertThat(submitted.getPublicationStatus()).isEqualTo(Competition.PublicationStatus.DRAFT);
        assertThat(submitted.getVerificationStatus()).isEqualTo(Competition.VerificationStatus.MANUAL_REVIEW_PENDING);
        assertThat(submitted.getSubmittedByUser().getId()).isEqualTo(member.getId());
        assertThat(submitted.getSubmissionSourceUrlHash()).isEqualTo(hash(SOURCE));
        mvc.perform(as(get("/api/competitions/" + submitted.getId()), member)).andExpect(status().isNotFound());
        mvc.perform(as(get(EXTRACTIONS + "/" + jobId), member))
                .andExpect(jsonPath("$.result.competitionId").value(submitted.getId()))
                .andExpect(jsonPath("$.result.status").value("SUBMITTED"));
        // 같은 URL 재요청은 이미 제출된 URL로 응답하며 미공개 ID는 숨긴다.
        for (User actor : List.of(member, other)) {
            mvc.perform(json(post(EXTRACTIONS), actor, "{\"url\":\"https://EXAMPLE.COM:443/contest/\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("EXISTS"))
                    .andExpect(jsonPath("$.competitionId").doesNotExist());
        }
        assertThat(competitions.count()).isEqualTo(1);
        assertThat(jobs.count()).isEqualTo(1);
        assertThat(subscriptions.count()).isEqualTo(1);
        verify(extractor, times(1)).extract(anyString(), any(Duration.class));
    }

    @Test
    void sameUrlFromAnotherUserJoinsTheInFlightJobAndAiRunsOnce() throws Exception {
        when(extractor.extract(eq(SOURCE), any(Duration.class))).thenReturn(extraction(LocalDate.of(2099, 1, 2)));
        long jobId = acceptedJobId(member, SOURCE);

        // 진행 중인 다른 사용자의 작업에 합류한다. 서로 다른 URL 표기여도 정규화가 같으면 같은 작업이다.
        mvc.perform(json(post(EXTRACTIONS), other, "{\"url\":\"https://EXAMPLE.com/contest/\"}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.jobId").value(jobId));
        // 한 번 합류한 사용자의 재요청은 구독을 늘리지 않는다.
        mvc.perform(json(post(EXTRACTIONS), other, "{\"url\":\"" + SOURCE + "\"}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.jobId").value(jobId));
        assertThat(jobs.count()).isEqualTo(1);
        assertThat(subscriptions.count()).isEqualTo(2);

        assertThat(worker.pollOnce()).isEqualTo(1);
        awaitTerminal(jobId);
        verify(extractor, times(1)).extract(anyString(), any(Duration.class));
        for (User actor : List.of(member, other)) {
            mvc.perform(as(get(EXTRACTIONS + "/" + jobId), actor))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUCCEEDED"));
        }
        // 접수하지 않은 사용자는 작업 존재를 알 수 없다.
        mvc.perform(as(get(EXTRACTIONS + "/" + jobId), third)).andExpect(status().isNotFound());
    }

    @Test
    void joiningAnExistingJobIsNotRejectedByTheLimitsThatGuardNewAiWork() throws Exception {
        // 사용자당 진행 중 2건, 전체 3건이 상한이다. 전체가 가득 차도 이미 있는 작업에 합류하는 것은 AI 작업을 늘리지 않는다.
        long first = acceptedJobId(member, SOURCE);
        acceptedJobId(member, "https://example.com/second");
        acceptedJobId(other, "https://example.com/other-one");
        mvc.perform(json(post(EXTRACTIONS), third, "{\"url\":\"https://example.com/brand-new\"}"))
                .andExpect(status().isServiceUnavailable());

        mvc.perform(json(post(EXTRACTIONS), third, "{\"url\":\"" + SOURCE + "\"}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.jobId").value(first));
        mvc.perform(json(post(EXTRACTIONS), other, "{\"url\":\"https://example.com/second\"}"))
                .andExpect(status().isAccepted());
        assertThat(jobs.count()).isEqualTo(3);
    }

    @Test
    void failedJobIsNotSharedSoTheNextRequesterGetsAFreshAttempt() throws Exception {
        when(extractor.extract(eq(SOURCE), any(Duration.class))).thenThrow(
                new AiCompetitionExtractClient.ExtractionUnavailable(HttpStatus.BAD_GATEWAY, "x", false));
        long failed = acceptedJobId(member, SOURCE);
        assertThat(worker.pollOnce()).isEqualTo(1);
        awaitTerminal(failed);
        assertThat(jobs.findById(failed).orElseThrow().getStatus()).isEqualTo(Status.FAILED);

        long fresh = acceptedJobId(other, SOURCE);
        assertThat(fresh).isNotEqualTo(failed);
    }

    @Test
    void missingDeadlineNeedsReviewAndAiCodesAndDatesAreNormalized() throws Exception {
        when(extractor.extract(eq(SOURCE), any(Duration.class))).thenReturn(extraction(null));
        long id = acceptedJobId(member, SOURCE);
        assertThat(worker.pollOnce()).isEqualTo(1);
        awaitTerminal(id);

        mvc.perform(as(get(EXTRACTIONS + "/" + id), member))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.result.status").value("NEEDS_REVIEW"))
                .andExpect(jsonPath("$.result.draft.title").value("학생 공모전"))
                .andExpect(jsonPath("$.result.draft.category").value("WEB_MOBILE_IT"))
                .andExpect(jsonPath("$.result.draft.activityType").value("COMPETITION"))
                .andExpect(jsonPath("$.result.draft.applicationStartAt").value("2098-12-31T15:00:00Z"))
                .andExpect(jsonPath("$.result.draft.urls[0].primary").value(true))
                .andExpect(jsonPath("$.result.requiredInputs[0].field").value("applicationEndAt"))
                .andExpect(jsonPath("$.result.requiredInputs[0].type").value("datetime"));
        assertThat(competitions.count()).isZero(); // 필수 정보가 부족하면 자동 제출하지 않는다.
        mvc.perform(json(post(EXTRACTIONS), other, "{\"url\":\"" + SOURCE + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.jobId").value(id))
                .andExpect(jsonPath("$.result.status").value("NEEDS_REVIEW"));
        verify(extractor, times(1)).extract(anyString(), any(Duration.class));
    }

    @Test
    void deadlockThenDuplicateConflictRetryTheSameAiResultInFreshTransactions() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        doAnswer(invocation -> {
            int attempt = attempts.incrementAndGet();
            if (attempt == 1) throw new CannotAcquireLockException("교착 회귀");
            if (attempt == 2) throw new ConflictException("중복 경합 회귀");
            return invocation.callRealMethod();
        }).when(competitionService).createByMember(any(), anyString(), any(), any(), any(), any());
        when(extractor.extract(eq(SOURCE), any(Duration.class))).thenReturn(extraction(LocalDate.of(2099, 1, 2)));
        long id = acceptedJobId(member, SOURCE);
        worker.execute(single(store.claim(1, Instant.now())));
        assertThat(jobs.findById(id).orElseThrow().getStatus()).isEqualTo(Status.SUCCEEDED);
        assertThat(competitions.count()).isEqualTo(1);
        assertThat(attempts).hasValue(3);
        verify(extractor, times(1)).extract(anyString(), any(Duration.class));
    }

    @Test
    void storedResultSizeOverflowRollsBackSubmissionAndFinishesAsInvalidResult() throws Exception {
        String emptyImageJson = objectMapper.writeValueAsString(extraction(LocalDate.of(2099, 1, 2)))
                .replace("\"images\":null", "\"images\":[\"https://image.example.com/\"]");
        String largeJson = emptyImageJson.replace("https://image.example.com/",
                "https://image.example.com/" + "x".repeat(CompetitionExtractionJob.MAX_RESULT_LENGTH - emptyImageJson.length()));
        assertThat(largeJson).hasSize(CompetitionExtractionJob.MAX_RESULT_LENGTH);
        when(extractor.extract(eq(SOURCE), any(Duration.class)))
                .thenReturn(objectMapper.readValue(largeJson, AiCompetitionExtractClient.Extraction.class));
        long id = acceptedJobId(member, SOURCE);
        worker.execute(single(store.claim(1, Instant.now())));
        CompetitionExtractionJob job = jobs.findById(id).orElseThrow();
        assertThat(job.getStatus()).isEqualTo(Status.FAILED);
        assertThat(job.getErrorCode()).isEqualTo("INVALID_RESULT");
        assertThat(competitions.count()).isZero();
        assertThat(urls.count()).isZero();
    }

    @Test
    void oldStoredAiJsonRemainsReadableAndGetDoesNotAutomaticallySubmitIt() throws Exception {
        long id = acceptedJobId(member, SOURCE);
        ClaimedJob run = single(store.claim(1, Instant.now()));
        String rawJson = objectMapper.writeValueAsString(extraction(LocalDate.of(2099, 1, 2)));
        transactions.executeWithoutResult(ignored -> assertThat(jobs.markSucceeded(id, run.token(), rawJson,
                Instant.now(), Instant.now().plusSeconds(3600))).isEqualTo(1));
        mvc.perform(as(get(EXTRACTIONS + "/" + id), member))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result.status").value("READY"));
        assertThat(competitions.count()).isZero();
    }

    @Test
    void submissionAndJobCompletionRollBackTogetherThenTheSameResultCanBeSaved() throws Exception {
        long id = acceptedJobId(member, SOURCE);
        ClaimedJob run = single(store.claim(1, Instant.now()));
        String resultJson = objectMapper.writeValueAsString(extractionWithOfficialLink("https://example.com/new-official"));
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new IllegalStateException("제출 저장 직후 실패");
        }).when(competitionService).createByMember(any(), anyString(), any(), any(), any(), any());

        assertThatThrownBy(() -> store.recordSuccess(run, resultJson, Instant.now()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(competitions.count()).isZero();
        assertThat(urls.count()).isZero();
        assertThat(jobs.findById(id).orElseThrow().getStatus()).isEqualTo(Status.RUNNING);
        assertThat(jobs.findById(id).orElseThrow().getResultJson()).isNull();

        doCallRealMethod().when(competitionService).createByMember(any(), anyString(), any(), any(), any(), any());
        assertThat(store.recordSuccess(run, resultJson, Instant.now())).isTrue();
        assertThat(store.recordSuccess(run, resultJson, Instant.now())).isFalse();
        assertThat(competitions.count()).isEqualTo(1);
        mvc.perform(as(get(EXTRACTIONS + "/" + id), member))
                .andExpect(jsonPath("$.result.status").value("SUBMITTED"));
    }

    @Test
    void expiredRunCannotSubmitEvenWithACompleteResult() throws Exception {
        long id = acceptedJobId(member, SOURCE);
        Instant now = Instant.now();
        ClaimedJob oldRun = single(store.claim(1, now));
        assertThat(store.recoverExpiredLeases(now.plusSeconds(181))).isEqualTo(1);
        String resultJson = objectMapper.writeValueAsString(extraction(LocalDate.of(2099, 1, 2)));
        assertThat(store.recordSuccess(oldRun, resultJson, now.plusSeconds(182))).isFalse();
        assertThat(competitions.count()).isZero();
        ClaimedJob newRun = single(store.claim(1, now.plusSeconds(240)));
        assertThat(store.recordSuccess(newRun, resultJson, now.plusSeconds(241))).isTrue();
        assertThat(competitions.count()).isEqualTo(1);
        assertThat(jobs.findById(id).orElseThrow().getStatus()).isEqualTo(Status.SUCCEEDED);
    }

    @Test
    void invalidActivityIsNotSubmittedEvenWithAllOtherFields() throws Exception {
        var valid = extraction(LocalDate.of(2099, 1, 2));
        var invalid = new AiCompetitionExtractClient.Extraction(valid.title(), valid.hostOrganization(),
                valid.targetParticipants(), valid.isForEnrolledOnly(), valid.applicationStartAt(), valid.applicationEndAt(),
                valid.totalPrizeAmount(), valid.prizeInfo(), "INVALID_ACTIVITY", valid.category(), valid.isTeam(),
                valid.summary(), valid.images(), valid.urls());
        when(extractor.extract(eq(SOURCE), any(Duration.class))).thenReturn(invalid);
        long id = acceptedJobId(member, SOURCE);
        worker.execute(single(store.claim(1, Instant.now())));
        mvc.perform(as(get(EXTRACTIONS + "/" + id), member))
                .andExpect(jsonPath("$.result.status").value("INVALID_ACTIVITY"));
        assertThat(competitions.count()).isZero();
    }

    @Test
    void revokedUniversityVerificationPreventsAutomaticSubmission() throws Exception {
        long id = acceptedJobId(member, SOURCE);
        member.revokeUniversityVerification();
        users.saveAndFlush(member);
        when(extractor.extract(eq(SOURCE), any(Duration.class))).thenReturn(extraction(LocalDate.of(2099, 1, 2)));
        worker.execute(single(store.claim(1, Instant.now())));
        CompetitionExtractionJob job = jobs.findById(id).orElseThrow();
        assertThat(job.getStatus()).isEqualTo(Status.FAILED);
        assertThat(job.getErrorCode()).isEqualTo("SUBMISSION_NOT_ALLOWED");
        assertThat(competitions.count()).isZero();
    }

    @Test
    void activeAdminCanAutomaticallySubmitWithoutUniversityVerification() throws Exception {
        when(extractor.extract(eq(SOURCE), any(Duration.class))).thenReturn(extraction(LocalDate.of(2099, 1, 2)));
        long id = acceptedJobId(admin, SOURCE);
        worker.execute(single(store.claim(1, Instant.now())));
        mvc.perform(as(get(EXTRACTIONS + "/" + id), admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result.status").value("SUBMITTED"));
        assertThat(competitions.findAll().getFirst().getSubmittedByUser().getId()).isEqualTo(admin.getId());
    }

    @Test
    void withdrawnRequesterIsNotAutomaticallySubmitted() throws Exception {
        long id = acceptedJobId(member, SOURCE);
        member.withdraw();
        users.saveAndFlush(member);
        when(extractor.extract(eq(SOURCE), any(Duration.class))).thenReturn(extraction(LocalDate.of(2099, 1, 2)));
        worker.execute(single(store.claim(1, Instant.now())));
        CompetitionExtractionJob job = jobs.findById(id).orElseThrow();
        assertThat(job.getStatus()).isEqualTo(Status.FAILED);
        assertThat(job.getErrorCode()).isEqualTo("SUBMISSION_NOT_ALLOWED");
        assertThat(competitions.count()).isZero();
    }

    @Test
    void sourceRegisteredAfterEnqueueIsNotSubmittedAgain() throws Exception {
        long id = acceptedJobId(member, SOURCE);
        mvc.perform(json(post(ADMIN), admin, """
                {"title":"기존 공고","category":"WEB_MOBILE_IT","summary":"소개","publicationStatus":"PUBLISHED",
                 "applicationEndAt":"2099-01-01T00:00:00Z",
                 "urls":[{"type":"SOURCE_ORIGINAL","url":"https://example.com/contest","primary":true}]}
                """)).andExpect(status().isCreated());
        when(extractor.extract(eq(SOURCE), any(Duration.class))).thenReturn(extraction(LocalDate.of(2099, 1, 2)));
        worker.execute(single(store.claim(1, Instant.now())));
        mvc.perform(as(get(EXTRACTIONS + "/" + id), member))
                .andExpect(jsonPath("$.result.status").value("EXISTS"))
                .andExpect(jsonPath("$.result.competitionId").value(competitions.findAll().getFirst().getId()));
        assertThat(competitions.count()).isEqualTo(1);
    }

    @Test
    void removedSynchronousPreviewEndpointIsNoLongerServed() throws Exception {
        // 동기 추출은 AI 응답(약 1분)을 HTTP 요청 안에서 기다려 서버 스레드를 붙잡고 호출 한도도 피했다. 비동기 /extractions만 남긴다.
        mvc.perform(json(post("/api/competitions/extract-preview"), member, "{\"url\":\"" + SOURCE + "\"}"))
                .andExpect(status().is4xxClientError());
        verifyNoInteractions(extractor);
        assertThat(jobs.count()).isZero();
    }

    @Test
    void existingUrlKeepsExistsMeaningWithoutJobDnsOrAi() throws Exception {
        mvc.perform(json(post(ADMIN), admin, """
                {"title":"기존 공고","category":"WEB_MOBILE_IT","summary":"소개","publicationStatus":"PUBLISHED",
                 "applicationEndAt":"2099-01-01T00:00:00Z",
                 "urls":[{"type":"RECRUITMENT","url":"https://example.com/contest","primary":true}]}
                """)).andExpect(status().isCreated());

        mvc.perform(json(post(EXTRACTIONS), member, "{\"url\":\"https://EXAMPLE.COM:443/contest/\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("EXISTS"))
                .andExpect(jsonPath("$.url").value(SOURCE))
                // 공개 중인 공모전이면 그 공모전을 보여 줄 수 있도록 ID를 함께 돌려준다.
                .andExpect(jsonPath("$.competitionId").value(competitions.findAll().getFirst().getId()))
                .andExpect(jsonPath("$.jobId").doesNotExist())
                .andExpect(header().doesNotExist("Location"));
        assertThat(jobs.count()).isZero();
        verifyNoInteractions(publicSource, extractor);
    }

    @Test
    void extractedOfficialLinkOfPublishedCompetitionShowsThatCompetitionInsteadOfDraft() throws Exception {
        String officialUrl = "https://official.example.com/contest";
        createCompetitionWithOfficialLink(officialUrl, "PUBLISHED");
        long competitionId = competitions.findAll().getFirst().getId();
        when(extractor.extract(eq(SOURCE), any(Duration.class))).thenReturn(extractionWithOfficialLink(officialUrl));

        long id = acceptedJobId(member, SOURCE);
        assertThat(worker.pollOnce()).isEqualTo(1);
        awaitTerminal(id);

        mvc.perform(as(get(EXTRACTIONS + "/" + id), member))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.result.status").value("EXISTS"))
                .andExpect(jsonPath("$.result.url").value(officialUrl))
                .andExpect(jsonPath("$.result.competitionId").value(competitionId))
                .andExpect(jsonPath("$.result.draft").doesNotExist())
                .andExpect(jsonPath("$.result.requiredInputs").doesNotExist());
        assertThat(competitions.count()).isEqualTo(1);
    }

    @Test
    void extractedOfficialLinkOfUnpublishedCompetitionOnlyTellsItAlreadyExists() throws Exception {
        String officialUrl = "https://official.example.com/contest";
        createCompetitionWithOfficialLink(officialUrl, "DRAFT");
        when(extractor.extract(eq(SOURCE), any(Duration.class))).thenReturn(extractionWithOfficialLink(officialUrl));

        long id = acceptedJobId(member, SOURCE);
        assertThat(worker.pollOnce()).isEqualTo(1);
        awaitTerminal(id);

        // 공개되지 않은 공모전은 상세 조회가 막히므로 ID를 노출하지 않고 존재만 알린다.
        mvc.perform(as(get(EXTRACTIONS + "/" + id), member))
                .andExpect(jsonPath("$.result.status").value("EXISTS"))
                .andExpect(jsonPath("$.result.url").value(officialUrl))
                .andExpect(jsonPath("$.result.competitionId").doesNotExist())
                .andExpect(jsonPath("$.result.draft").doesNotExist());
    }

    @Test
    void newOfficialLinkAutomaticallySubmitsAndKeepsSubmittedResultOnRepeatedReads() throws Exception {
        when(extractor.extract(eq(SOURCE), any(Duration.class)))
                .thenReturn(extractionWithOfficialLink("https://official.example.com/new"));

        long id = acceptedJobId(member, SOURCE);
        assertThat(worker.pollOnce()).isEqualTo(1);
        awaitTerminal(id);

        mvc.perform(as(get(EXTRACTIONS + "/" + id), member))
                .andExpect(jsonPath("$.result.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.result.competitionId").value(competitions.findAll().getFirst().getId()))
                .andExpect(jsonPath("$.result.draft.title").value("학생 공모전"));
        mvc.perform(as(get(EXTRACTIONS + "/" + id), member))
                .andExpect(jsonPath("$.result.status").value("SUBMITTED"));
        assertThat(competitions.count()).isEqualTo(1);
    }

    @Test
    void authenticationVerificationAndInputValidationAreKept() throws Exception {
        String body = "{\"url\":\"" + SOURCE + "\"}";
        mvc.perform(post(EXTRACTIONS).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(EXTRACTIONS + "/1")).andExpect(status().isUnauthorized());
        mvc.perform(json(post(EXTRACTIONS), unverified, body)).andExpect(status().isForbidden());
        mvc.perform(as(get(EXTRACTIONS + "/1"), unverified)).andExpect(status().isForbidden());
        mvc.perform(json(post(EXTRACTIONS), member, "{\"url\":\" \"}")).andExpect(status().isBadRequest());
        mvc.perform(json(post(EXTRACTIONS), member, "{\"url\":\"https://example.com/" + "a".repeat(2000) + "\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post(EXTRACTIONS), member, "{\"url\":\"ftp://example.com/x\"}"))
                .andExpect(status().isBadRequest());

        doThrow(new IllegalArgumentException("공개 인터넷 공고 URL만 추출할 수 있습니다."))
                .when(publicSource).requirePublicAddress("https://internal.example.com/x");
        mvc.perform(json(post(EXTRACTIONS), member, "{\"url\":\"https://internal.example.com/x\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("공개 인터넷 공고 URL만 추출할 수 있습니다."));

        when(extractor.isConfigured()).thenReturn(false);
        mvc.perform(json(post(EXTRACTIONS), member, body)).andExpect(status().isServiceUnavailable());
        assertThat(jobs.count()).isZero();
    }

    @Test
    void sameUrlInFlightIsReusedAndPerUserAndGlobalLimitsRejectWithRetryAfter() throws Exception {
        long first = acceptedJobId(member, SOURCE);
        mvc.perform(json(post(EXTRACTIONS), member, "{\"url\":\"https://example.com/contest/\"}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.jobId").value(first));
        acceptedJobId(member, "https://example.com/second");
        mvc.perform(json(post(EXTRACTIONS), member, "{\"url\":\"https://example.com/third\"}"))
                .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "30"));

        acceptedJobId(other, "https://example.com/other-one");
        mvc.perform(json(post(EXTRACTIONS), other, "{\"url\":\"https://example.com/other-two\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "30"))
                .andExpect(jsonPath("$.code").value(503));
        assertThat(jobs.count()).isEqualTo(3);
    }

    @Test
    void hourlyCreationLimitCountsFinishedJobsToo() throws Exception {
        when(extractor.extract(anyString(), any(Duration.class))).thenThrow(
                new AiCompetitionExtractClient.ExtractionUnavailable(HttpStatus.BAD_GATEWAY, "x", false));
        for (int i = 0; i < 4; i++) {
            long id = acceptedJobId(member, "https://example.com/hourly-" + i);
            assertThat(worker.pollOnce()).isEqualTo(1);
            awaitTerminal(id);
        }
        mvc.perform(json(post(EXTRACTIONS), member, "{\"url\":\"https://example.com/hourly-5\"}"))
                .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "600"));
    }

    @Test
    void transientFailuresRetryWithBackoffUntilFinalFailureWithSafeMessage() throws Exception {
        long id = acceptedJobId(member, SOURCE);
        Instant t0 = Instant.now();
        when(extractor.extract(eq(SOURCE), any(Duration.class))).thenThrow(
                new AiCompetitionExtractClient.ExtractionUnavailable(HttpStatus.GATEWAY_TIMEOUT,
                        "공모전 추출 응답 시간이 초과됐습니다.", true, "AI 응답 시간 초과(TimeoutException)"));

        ClaimedJob attempt1 = single(store.claim(5, t0));
        worker.execute(attempt1);
        assertThat(failedEvents()).isEmpty(); // 재시도가 남은 실패는 알리지 않는다.
        CompetitionExtractionJob afterFirst = jobs.findById(id).orElseThrow();
        assertThat(afterFirst.getStatus()).isEqualTo(Status.PENDING);
        assertThat(afterFirst.getErrorCode()).isEqualTo("AI_TIMEOUT");
        assertThat(afterFirst.getLeaseToken()).isNull();
        assertThat(afterFirst.getNextAttemptAt()).isAfter(t0.plusSeconds(29));
        assertThat(store.claim(5, t0.plusSeconds(10))).isEmpty();
        mvc.perform(as(get(EXTRACTIONS + "/" + id), member))
                .andExpect(jsonPath("$.status").value("PENDING")).andExpect(jsonPath("$.error").doesNotExist());

        ClaimedJob attempt2 = single(store.claim(5, t0.plus(Duration.ofMinutes(10))));
        assertThat(attempt2.attemptCount()).isEqualTo(2);
        worker.execute(attempt2);
        assertThat(jobs.findById(id).orElseThrow().getNextAttemptAt()).isAfter(Instant.now().plusSeconds(59));
        assertThat(failedEvents()).isEmpty();

        // 재시도도 접수 시각 기준 pending-timeout(15분) 안에서만 선점된다. 그 뒤면 QUEUE_TIMEOUT으로 끝난다.
        ClaimedJob attempt3 = single(store.claim(5, t0.plus(Duration.ofMinutes(14))));
        worker.execute(attempt3);
        mvc.perform(as(get(EXTRACTIONS + "/" + id), member))
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.attemptCount").value(3))
                .andExpect(jsonPath("$.error.code").value("AI_TIMEOUT"))
                .andExpect(jsonPath("$.error.message").value("공모전 추출 응답 시간이 초과됐습니다."));
        CompetitionExtractionJob failed = jobs.findById(id).orElseThrow();
        assertThat(failed.getActiveKey()).isNull();
        // 실패 작업은 관리자가 확인할 수 있도록 성공 결과(24시간)보다 오래(30일) 보관한다.
        assertThat(failed.getExpiresAt()).isAfter(failed.getCompletedAt().plus(Duration.ofDays(29)));
        assertThat(failed.getErrorDetail()).isEqualTo("AI 응답 시간 초과(TimeoutException)");
        // 세 번째 시도까지 실패해 최종 확정될 때 한 번만 알린다.
        assertThat(failedEvents()).singleElement().satisfies(event -> {
            assertThat(event.jobId()).isEqualTo(id);
            assertThat(event.errorCode()).isEqualTo("AI_TIMEOUT");
            assertThat(event.attemptCount()).isEqualTo(3);
            assertThat(event.waitingUsers()).isEqualTo(1);
            assertThat(event.sourceUrl()).isEqualTo(SOURCE);
        });
        // 회원 응답에는 관리자용 원인 요약을 내보내지 않는다.
        mvc.perform(as(get(EXTRACTIONS + "/" + id), member)).andExpect(jsonPath("$.error.detail").doesNotExist())
                .andExpect(jsonPath("$.errorDetail").doesNotExist());

        // 최종 실패 뒤에는 같은 URL로 새 작업을 만들 수 있다.
        assertThat(acceptedJobId(member, SOURCE)).isNotEqualTo(id);
    }

    @Test
    void permanentFailuresAndUnexpectedErrorsFailImmediatelyWithoutLeakingInternals() throws Exception {
        long rejected = acceptedJobId(member, "https://example.com/rejected");
        when(extractor.extract(eq("https://example.com/rejected"), any(Duration.class))).thenThrow(
                new AiCompetitionExtractClient.ExtractionUnavailable(HttpStatus.BAD_GATEWAY, "공모전 추출 서비스 응답을 받지 못했습니다.", false));
        worker.execute(single(store.claim(5, Instant.now())));
        assertThat(jobs.findById(rejected).orElseThrow()).satisfies(job -> {
            assertThat(job.getStatus()).isEqualTo(Status.FAILED);
            assertThat(job.getErrorCode()).isEqualTo("AI_REJECTED");
            assertThat(job.getAttemptCount()).isEqualTo(1);
        });

        long broken = acceptedJobId(member, "https://example.com/broken");
        when(extractor.extract(eq("https://example.com/broken"), any(Duration.class)))
                .thenThrow(new IllegalStateException("db password=secret at line 3"));
        worker.execute(single(store.claim(5, Instant.now())));
        mvc.perform(as(get(EXTRACTIONS + "/" + broken), member))
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.error.message").value("공모전 정보를 추출하지 못했습니다."));
    }

    @Test
    void executionRechecksPublicAddressBeforeCallingAi() throws Exception {
        long id = acceptedJobId(member, SOURCE);
        doThrow(new IllegalArgumentException("공개 인터넷 공고 URL만 추출할 수 있습니다."))
                .when(publicSource).requirePublicAddress(SOURCE);
        worker.execute(single(store.claim(5, Instant.now())));
        assertThat(jobs.findById(id).orElseThrow().getErrorCode()).isEqualTo("INVALID_SOURCE");
        verify(extractor, never()).extract(anyString(), any(Duration.class));
    }

    @Test
    void expiredLeaseIsRecoveredAndLateResponseFromOldRunCannotOverwrite() throws Exception {
        long id = acceptedJobId(member, SOURCE);
        Instant t0 = Instant.now();
        ClaimedJob oldRun = single(store.claim(5, t0));

        assertThat(store.recoverExpiredLeases(t0.plusSeconds(179))).isZero();
        assertThat(store.recoverExpiredLeases(t0.plusSeconds(181))).isEqualTo(1);
        CompetitionExtractionJob recovered = jobs.findById(id).orElseThrow();
        assertThat(recovered.getStatus()).isEqualTo(Status.PENDING);
        assertThat(recovered.getErrorCode()).isEqualTo("LEASE_EXPIRED");

        ClaimedJob newRun = single(store.claim(5, t0.plus(Duration.ofMinutes(10))));
        assertThat(newRun.token()).isNotEqualTo(oldRun.token());
        assertThat(store.recordSuccess(oldRun, "{\"title\":\"옛 응답\"}", Instant.now())).isFalse();
        assertThat(store.recordFailure(oldRun, "AI_REJECTED", "x", null, false, Instant.now())).isFalse();
        assertThat(store.recordSuccess(newRun, "{\"title\":\"새 응답\"}", Instant.now())).isTrue();
        assertThat(store.recordSuccess(newRun, "{\"title\":\"중복 저장\"}", Instant.now())).isFalse();
        assertThat(jobs.findById(id).orElseThrow().getResultJson()).contains("새 응답");
        assertThat(failedEvents()).isEmpty();
    }

    @Test
    void exhaustedLeaseRecoveriesEndAsFailedAndReportOnlyTheFinalOne() throws Exception {
        long id = acceptedJobId(member, SOURCE);
        Instant t0 = Instant.now();
        // 서버 재시작 등으로 세 번 연속 실행이 끝나지 못했다. 앞의 두 번은 재대기하고 알리지 않는다.
        single(store.claim(5, t0));
        assertThat(store.recoverExpiredLeases(t0.plusSeconds(181))).isEqualTo(1);
        single(store.claim(5, t0.plus(Duration.ofMinutes(5))));
        assertThat(store.recoverExpiredLeases(t0.plus(Duration.ofMinutes(5)).plusSeconds(181))).isEqualTo(1);
        assertThat(failedEvents()).isEmpty();
        single(store.claim(5, t0.plus(Duration.ofMinutes(10))));
        assertThat(store.recoverExpiredLeases(t0.plus(Duration.ofMinutes(10)).plusSeconds(181))).isEqualTo(1);

        CompetitionExtractionJob failed = jobs.findById(id).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(Status.FAILED);
        assertThat(failed.getErrorCode()).isEqualTo("LEASE_EXPIRED");
        assertThat(failed.getErrorDetail()).contains("임대 만료");
        assertThat(failedEvents()).singleElement().satisfies(event -> {
            assertThat(event.jobId()).isEqualTo(id);
            assertThat(event.errorCode()).isEqualTo("LEASE_EXPIRED");
            assertThat(event.attemptCount()).isEqualTo(3);
        });
    }

    @Test
    void finalFailureIsListedForAdminsOnlyWithWaitingUsersAndFilters() throws Exception {
        when(extractor.extract(eq(SOURCE), any(Duration.class))).thenThrow(
                new AiCompetitionExtractClient.ExtractionUnavailable(HttpStatus.BAD_GATEWAY, "x", false,
                        "AI 서버가 HTTP 400로 응답"));
        long failedId = acceptedJobId(member, SOURCE);
        acceptedJobId(other, SOURCE); // 같은 작업에 합류한 회원
        assertThat(worker.pollOnce()).isEqualTo(1);
        awaitTerminal(failedId);
        long okId = acceptedJobId(member, "https://example.com/ok");
        when(extractor.extract(eq("https://example.com/ok"), any(Duration.class))).thenReturn(extraction(LocalDate.of(2099, 1, 2)));
        assertThat(worker.pollOnce()).isEqualTo(1);
        awaitTerminal(okId);

        mvc.perform(as(get(FAILURES), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.failures[0].jobId").value(failedId))
                .andExpect(jsonPath("$.failures[0].sourceUrl").value(SOURCE))
                .andExpect(jsonPath("$.failures[0].errorCode").value("AI_REJECTED"))
                .andExpect(jsonPath("$.failures[0].errorDetail").value("AI 서버가 HTTP 400로 응답"))
                .andExpect(jsonPath("$.failures[0].attemptCount").value(1))
                .andExpect(jsonPath("$.failures[0].waitingUsers").value(2))
                .andExpect(jsonPath("$.failures[0].requestedAt").isNotEmpty())
                .andExpect(jsonPath("$.failures[0].failedAt").isNotEmpty());
        // 성공한 작업은 목록에 없다.
        mvc.perform(as(get(FAILURES), admin)).andExpect(jsonPath("$.failures[?(@.jobId == " + okId + ")]").isEmpty());

        mvc.perform(as(get(FAILURES).param("errorCode", "AI_REJECTED"), admin)).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(as(get(FAILURES).param("errorCode", "AI_TIMEOUT"), admin)).andExpect(jsonPath("$.totalElements").value(0));
        Instant now = Instant.now();
        mvc.perform(as(get(FAILURES).param("from", now.minusSeconds(60).toString()).param("to", now.plusSeconds(60).toString()), admin))
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(as(get(FAILURES).param("from", now.plusSeconds(60).toString()), admin))
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(as(get(FAILURES).param("from", now.toString()).param("to", now.toString()), admin))
                .andExpect(status().isBadRequest());
        for (String[] param : List.of(new String[]{"size", "101"}, new String[]{"size", "0"}, new String[]{"page", "-1"})) {
            mvc.perform(as(get(FAILURES).param(param[0], param[1]), admin)).andExpect(status().isBadRequest());
        }
        // page × size가 정수 범위 안인 가장 큰 페이지는 빈 목록이고, 그다음부터 거절한다.
        mvc.perform(as(get(FAILURES).param("size", "100").param("page", "21474836"), admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.failures").isEmpty());
        for (var tooLarge : List.of(get(FAILURES).param("page", "2147483647"),
                get(FAILURES).param("size", "100").param("page", "21474837"))) {
            mvc.perform(as(tooLarge, admin)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("요청한 페이지가 너무 큽니다."));
        }

        // 일반 회원과 비로그인은 볼 수 없다.
        mvc.perform(as(get(FAILURES), member)).andExpect(status().isForbidden());
        mvc.perform(get(FAILURES)).andExpect(status().isUnauthorized());
    }

    @Test
    void stalePendingExpiresAndExpiredTerminalJobsArePurged() throws Exception {
        long id = acceptedJobId(member, SOURCE);
        Instant t0 = Instant.now();
        assertThat(store.expireStalePending(t0.plus(Duration.ofMinutes(14)))).isZero();
        assertThat(store.expireStalePending(t0.plus(Duration.ofMinutes(16)))).isEqualTo(1);
        CompetitionExtractionJob expired = jobs.findById(id).orElseThrow();
        assertThat(expired.getStatus()).isEqualTo(Status.FAILED);
        assertThat(expired.getErrorCode()).isEqualTo("QUEUE_TIMEOUT");
        assertThat(expired.getErrorDetail()).isNotBlank();
        assertThat(failedEvents()).singleElement().satisfies(event -> {
            assertThat(event.jobId()).isEqualTo(id);
            assertThat(event.errorCode()).isEqualTo("QUEUE_TIMEOUT");
            assertThat(event.attemptCount()).isZero();
        });

        // 실패 작업은 24시간이 지나도 관리자 확인용으로 남고, 30일이 지나면 정리된다(구독 행도 함께 지워진다).
        assertThat(store.purgeExpired(t0.plus(Duration.ofHours(25)))).isZero();
        assertThat(store.purgeExpired(t0.plus(Duration.ofDays(29)))).isZero();
        assertThat(store.purgeExpired(t0.plus(Duration.ofDays(31)))).isEqualTo(1);
        assertThat(jobs.existsById(id)).isFalse();
        assertThat(subscriptions.count()).isZero();
    }

    @Test
    void workerPollBeforeRecoveryExpiresOverduePendingWithoutCallingAi() throws Exception {
        // 서버 재시작: scheduledPoll(2초 후)이 scheduledRecovery(30초 후)보다 먼저 돈다. 대기 기한이 지난 작업은 AI로 가면 안 된다.
        Instant now = Instant.now();
        String staleUrl = "https://example.com/stale";
        String freshUrl = "https://example.com/fresh";
        long staleId = store.enqueue(member.getId(), staleUrl, hash(staleUrl), now.minus(Duration.ofMinutes(16))).job().getId();
        long freshId = store.enqueue(member.getId(), freshUrl, hash(freshUrl), now.minusSeconds(1)).job().getId();
        when(extractor.extract(eq(freshUrl), any(Duration.class))).thenReturn(extraction(LocalDate.of(2099, 1, 2)));

        assertThat(worker.pollOnce()).isEqualTo(1);
        awaitTerminal(freshId);

        CompetitionExtractionJob stale = jobs.findById(staleId).orElseThrow();
        assertThat(stale.getStatus()).isEqualTo(Status.FAILED);
        assertThat(stale.getErrorCode()).isEqualTo("QUEUE_TIMEOUT");
        assertThat(stale.getAttemptCount()).isZero();
        assertThat(jobs.findById(freshId).orElseThrow().getStatus()).isEqualTo(Status.SUCCEEDED);
        verify(extractor, never()).extract(eq(staleUrl), any(Duration.class));
        verify(extractor, times(1)).extract(eq(freshUrl), any(Duration.class));
        verify(publicSource, never()).requirePublicAddress(staleUrl);
    }

    @Test
    void completedJobNotifiesEveryWaitingMemberAndQueuesPushInTheSameCommit() throws Exception {
        long id = acceptedJobId(member, SOURCE);
        mvc.perform(json(post(EXTRACTIONS), other, "{\"url\":\"" + SOURCE + "\"}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.jobId").value(id));
        Instant now = Instant.now();
        PushDevice memberPhone = devices.saveAndFlush(PushDevice.register(member, "install-member-1",
                "ExponentPushToken[member]", PushDevice.Platform.IOS, "1.0.0", now));
        PushDevice otherOldPhone = PushDevice.register(other, "install-other-1", "ExponentPushToken[other]",
                PushDevice.Platform.ANDROID, null, now);
        otherOldPhone.deactivate(PushDevice.Reasons.LOGGED_OUT, now);
        devices.saveAndFlush(otherOldPhone);
        devices.saveAndFlush(PushDevice.register(third, "install-third-1", "ExponentPushToken[third]",
                PushDevice.Platform.IOS, null, now));
        ClaimedJob run = single(store.claim(1, now));

        assertThat(store.recordSuccess(run, objectMapper.writeValueAsString(extraction(LocalDate.of(2099, 1, 2))), now)).isTrue();

        Long competitionId = competitions.findAll().getFirst().getId();
        List<Notification> created = notifications.findAll();
        // 작업을 기다린 두 회원 모두에게, 구독하지 않은 회원에게는 만들지 않는다.
        assertThat(created).extracting(n -> n.getUser().getId())
                .containsExactlyInAnyOrder(member.getId(), other.getId());
        assertThat(created).allSatisfy(n -> {
            assertThat(n.getNotificationType()).isEqualTo(Notification.Type.COMPETITION_EXTRACTION_SUBMITTED);
            assertThat(n.getActionPath()).isEqualTo("/competitions/extractions/" + id);
            assertThat(n.getBody()).contains("학생 공모전");
            assertThat(n.getPayload()).contains("\"competitionId\":" + competitionId).contains("\"resultStatus\":\"SUBMITTED\"");
            assertThat(n.getReadAt()).isNull();
        });
        // 활성 기기에만 발송 대기가 생긴다(비활성 기기·비구독 회원 기기는 제외).
        List<PushDelivery> queued = deliveries.findAll();
        assertThat(queued).singleElement().satisfies(delivery -> {
            assertThat(delivery.getDevice().getId()).isEqualTo(memberPhone.getId());
            assertThat(delivery.getStatus()).isEqualTo(PushDelivery.Status.PENDING);
        });

        // 같은 실행의 재저장은 반영되지 않으므로 알림도 늘지 않는다.
        assertThat(store.recordSuccess(run, objectMapper.writeValueAsString(extraction(LocalDate.of(2099, 1, 2))), now)).isFalse();
        assertThat(notifications.count()).isEqualTo(2);
        assertThat(deliveries.count()).isEqualTo(1);
    }

    @Test
    void notificationFailureRollsBackCompletionAndSubmissionTogether() throws Exception {
        long id = acceptedJobId(member, SOURCE);
        devices.saveAndFlush(PushDevice.register(member, "install-member-1", "ExponentPushToken[member]",
                PushDevice.Platform.IOS, null, Instant.now()));
        ClaimedJob run = single(store.claim(1, Instant.now()));
        String resultJson = objectMapper.writeValueAsString(extraction(LocalDate.of(2099, 1, 2)));
        // createAll은 MANDATORY라 stub 호출 자체도 트랜잭션 안에서 해야 한다.
        transactions.executeWithoutResult(status ->
                doThrow(new IllegalStateException("알림 저장 실패")).when(notificationService).createAll(any(), any()));

        assertThatThrownBy(() -> store.recordSuccess(run, resultJson, Instant.now())).isInstanceOf(IllegalStateException.class);
        assertThat(jobs.findById(id).orElseThrow().getStatus()).isEqualTo(Status.RUNNING);
        assertThat(competitions.count()).isZero();
        assertThat(notifications.count()).isZero();
        assertThat(deliveries.count()).isZero();

        transactions.executeWithoutResult(status -> doCallRealMethod().when(notificationService).createAll(any(), any()));
        assertThat(store.recordSuccess(run, resultJson, Instant.now())).isTrue();
        assertThat(competitions.count()).isEqualTo(1);
        assertThat(notifications.count()).isEqualTo(1);
        assertThat(deliveries.count()).isEqualTo(1);
    }

    @Test
    void incompleteResultNotifiesThatTheMemberMustReviewIt() throws Exception {
        long id = acceptedJobId(member, SOURCE);
        ClaimedJob run = single(store.claim(1, Instant.now()));

        assertThat(store.recordSuccess(run, objectMapper.writeValueAsString(extraction(null)), Instant.now())).isTrue();

        assertThat(competitions.count()).isZero();
        assertThat(notifications.findAll()).singleElement().satisfies(n -> {
            assertThat(n.getNotificationType()).isEqualTo(Notification.Type.COMPETITION_EXTRACTION_NEEDS_REVIEW);
            assertThat(n.getActionPath()).isEqualTo("/competitions/extractions/" + id);
            assertThat(n.getPayload()).contains("\"resultStatus\":\"NEEDS_REVIEW\"").doesNotContain("competitionId");
        });
    }

    @Test
    void onlyTheFinalFailureNotifiesWaitingMembers() throws Exception {
        long id = acceptedJobId(member, SOURCE);
        Instant t0 = Instant.now();
        ClaimedJob first = single(store.claim(1, t0));
        assertThat(store.recordFailure(first, "AI_TIMEOUT", "시간 초과", "detail", true, t0)).isTrue();
        assertThat(notifications.count()).isZero(); // 재시도가 남은 실패는 알리지 않는다.

        ClaimedJob second = single(store.claim(1, t0.plus(Duration.ofMinutes(10))));
        assertThat(store.recordFailure(second, "AI_REJECTED", "추출 거부", "detail", false, t0.plus(Duration.ofMinutes(10)))).isTrue();

        assertThat(notifications.findAll()).singleElement().satisfies(n -> {
            assertThat(n.getUser().getId()).isEqualTo(member.getId());
            assertThat(n.getNotificationType()).isEqualTo(Notification.Type.COMPETITION_EXTRACTION_FAILED);
            assertThat(n.getDedupKey()).isEqualTo("competition-extraction:" + id + ":" + member.getId());
            assertThat(n.getPayload()).contains("\"errorCode\":\"AI_REJECTED\"");
        });
    }

    @Test
    void stalePendingExpiryAlsoNotifiesWaitingMembers() throws Exception {
        acceptedJobId(member, SOURCE);

        assertThat(store.expireStalePending(Instant.now().plus(Duration.ofHours(1)))).isEqualTo(1);

        assertThat(notifications.findAll()).singleElement()
                .extracting(Notification::getNotificationType).isEqualTo(Notification.Type.COMPETITION_EXTRACTION_FAILED);
    }

    private void createCompetitionWithOfficialLink(String officialUrl, String publicationStatus) throws Exception {
        mvc.perform(json(post(ADMIN), admin, """
                {"title":"기존 공고","category":"WEB_MOBILE_IT","summary":"소개","publicationStatus":"%s",
                 "applicationEndAt":"2099-01-01T00:00:00Z",
                 "urls":[{"type":"OFFICIAL","url":"%s","primary":true}]}
                """.formatted(publicationStatus, officialUrl))).andExpect(status().isCreated());
    }

    private AiCompetitionExtractClient.Extraction extractionWithOfficialLink(String officialUrl) {
        return new AiCompetitionExtractClient.Extraction("학생 공모전", "기관", "대학생", null,
                LocalDate.of(2099, 1, 1), LocalDate.of(2099, 1, 2), null, null, "CONTEST",
                List.of("IT_DEVELOP"), false, "공고 설명", null,
                List.of(new AiCompetitionExtractClient.ExtractedUrl("OFFICIAL", officialUrl)));
    }

    private List<CompetitionExtractionFailedEvent> failedEvents() {
        return events.stream(CompetitionExtractionFailedEvent.class).toList();
    }

    private long acceptedJobId(User actor, String url) throws Exception {
        MvcResult result = mvc.perform(json(post(EXTRACTIONS), actor, "{\"url\":\"" + url + "\"}"))
                .andExpect(status().isAccepted()).andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("jobId").asLong();
    }

    private void awaitTerminal(long jobId) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            if (jobs.findById(jobId).orElseThrow().isTerminal() && worker.inFlight() == 0) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("job did not finish: " + jobs.findById(jobId).orElseThrow().getStatus());
    }

    private String hash(String url) {
        return normalizer.normalize(url).hash();
    }

    private static ClaimedJob single(List<ClaimedJob> claimed) {
        assertThat(claimed).hasSize(1);
        return claimed.getFirst();
    }

    private User verified(String key, String universityEmail) {
        User user = User.createOAuthUser(key + "@example.com", key, User.OAuthProvider.KAKAO, key);
        user.verifyUniversityEmail(universityEmail);
        return users.saveAndFlush(user);
    }

    private AiCompetitionExtractClient.Extraction extraction(LocalDate deadline) {
        return new AiCompetitionExtractClient.Extraction("학생 공모전", "기관", "대학생", null,
                LocalDate.of(2099, 1, 1), deadline, null, null, "CONTEST",
                List.of("IT_DEVELOP"), false, "공고 설명", null, null);
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, User actor, String body) {
        return as(request, actor).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, User actor) {
        return request.header("Authorization", "Bearer " + jwt.generateAccessToken(actor)).with(servletRequest -> {
            servletRequest.setServletPath(servletRequest.getRequestURI());
            return servletRequest;
        });
    }
}
