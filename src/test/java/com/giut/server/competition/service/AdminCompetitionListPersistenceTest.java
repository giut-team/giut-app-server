package com.giut.server.competition.service;

import com.giut.server.auth.security.JwtProvider;
import com.giut.server.competition.dto.request.AiActivityType;
import com.giut.server.competition.dto.request.AiCompetitionRequest;
import com.giut.server.competition.dto.request.AiTargetParticipants;
import com.giut.server.competition.dto.request.CompetitionUrlRequest;
import com.giut.server.competition.dto.request.CreateCompetitionRequest;
import com.giut.server.competition.dto.request.ReviewCompetitionSubmissionRequest;
import com.giut.server.competition.dto.request.UpsertCompetitionRequest;
import com.giut.server.competition.dto.response.AdminCompetitionResponse;
import com.giut.server.competition.dto.response.CompetitionRegistrationSource;
import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.entity.CompetitionUrl;
import com.giut.server.competition.entity.CompetitionVerificationLog;
import com.giut.server.competition.repository.CompetitionRepository;
import com.giut.server.competition.repository.CompetitionUrlRepository;
import com.giut.server.competition.repository.CompetitionVerificationLogRepository;
import com.giut.server.global.exception.ConflictException;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Requests use real security and service transactions; cleanup targets this disposable H2 DB only. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_admin_competition_list;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "logging.level.org.hibernate.SQL=OFF", "logging.level.org.hibernate.orm.jdbc.bind=OFF"
})
class AdminCompetitionListPersistenceTest {
    private static final String PATH = "/api/admin/competitions";
    @Autowired private WebApplicationContext context;
    @Autowired private JwtProvider jwt;
    @Autowired private UserRepository users;
    @Autowired private CompetitionRepository competitions;
    @Autowired private CompetitionUrlRepository urls;
    @Autowired private CompetitionVerificationLogRepository logs;
    @Autowired private CompetitionService service;
    @Autowired private CompetitionSeedService seeds;
    private MockMvc mvc;
    private User admin;
    private User otherAdmin;
    private User verified;
    private User unverified;
    private int urlSequence;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        admin = users.saveAndFlush(User.createAdmin("created-admin@example.com", "hash", "관리자"));
        otherAdmin = users.saveAndFlush(User.createAdmin("created-other@example.com", "hash", "다른 관리자"));
        verified = User.createOAuthUser("created-student@example.com", "학생", User.OAuthProvider.KAKAO, "created-student");
        verified.verifyUniversityEmail("created-student@uos.ac.kr");
        verified = users.saveAndFlush(verified);
        unverified = users.saveAndFlush(User.createOAuthUser("created-unverified@example.com", "미인증",
                User.OAuthProvider.KAKAO, "created-unverified"));
    }

    @AfterEach
    void cleanUp() {
        logs.deleteAll();
        urls.deleteAll();
        competitions.deleteAll();
        users.deleteAll();
    }

    @Test
    void prizeInformationIsRetainedOnLegacyUpdateAndCanBeCleared() throws Exception {
        String body = """
                {"title":"상금", "category":"WEB_MOBILE_IT", "summary":"소개",
                 "publicationStatus":"PUBLISHED", "applicationEndAt":"2099-01-01T00:00:00Z",
                 "urls":[{"type":"RECRUITMENT","url":"https://example.com/prize","primary":true}]}
                """;
        String withPrize = body.replace("\"title\":\"상금\",", "\"prizeInfo\":\"대상 500만 원\",\"title\":\"상금\",");
        mvc.perform(as(admin, post(PATH)).contentType(MediaType.APPLICATION_JSON).content(withPrize))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.prizeInfo").value("대상 500만 원"));
        Long id = competitions.findAll().getFirst().getId();
        mvc.perform(as(admin, put(PATH + "/" + id)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.prizeInfo").value("대상 500만 원"));
        String clearPrize = body.replace("\"title\":\"상금\",", "\"prizeInfo\":\"\",\"title\":\"상금\",");
        mvc.perform(as(admin, put(PATH + "/" + id)).contentType(MediaType.APPLICATION_JSON).content(clearPrize))
                .andExpect(status().isOk()).andExpect(jsonPath("$.prizeInfo").value(nullValue()));
    }

    @Test
    void adminCanCreateAndUpdateTotalPrizeWhileLegacyUpdatesKeepIt() throws Exception {
        String body = """
                {"title":"총상금", "category":"WEB_MOBILE_IT", "summary":"소개",
                 "publicationStatus":"PUBLISHED", "applicationEndAt":"2099-01-01T00:00:00Z",
                 "urls":[{"type":"RECRUITMENT","url":"https://example.com/total-prize","primary":true}]}
                """;
        String create = body.replace("\"title\":\"총상금\",", "\"totalPrizeAmount\":10000000,\"title\":\"총상금\",");
        mvc.perform(as(admin, post(PATH)).contentType(MediaType.APPLICATION_JSON).content(create))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.totalPrizeAmount").value(10000000));
        Long id = competitions.findAll().getFirst().getId();
        mvc.perform(as(admin, put(PATH + "/" + id)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalPrizeAmount").value(10000000));
        String update = body.replace("\"title\":\"총상금\",", "\"totalPrizeAmount\":0,\"title\":\"총상금\",");
        mvc.perform(as(admin, put(PATH + "/" + id)).contentType(MediaType.APPLICATION_JSON).content(update))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalPrizeAmount").value(0));
        mvc.perform(as(verified, get("/api/competitions/" + id)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalPrizeAmount").value(0));
    }

    @Test
    void activityTypeCanBeSetFilteredAndLegacyUpdatePreservesIt() throws Exception {
        String body = """
                {"title":"행사", "category":"WEB_MOBILE_IT", "summary":"소개",
                 "publicationStatus":"PUBLISHED", "applicationEndAt":"2099-01-01T00:00:00Z",
                 "urls":[{"type":"RECRUITMENT","url":"https://example.com/activity","primary":true}]}
                """;
        String withType = body.replace("\"title\":\"행사\",", "\"title\":\"행사\",\"activityType\":\"EDUCATION_PROGRAM\",");
        mvc.perform(as(admin, post(PATH)).contentType(MediaType.APPLICATION_JSON).content(withType))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.activityType").value("EDUCATION_PROGRAM"));
        Long id = competitions.findAll().getFirst().getId();
        mvc.perform(as(admin, put(PATH + "/" + id)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.activityType").value("EDUCATION_PROGRAM"));
        mvc.perform(as(admin, get(PATH).param("activityType", "EDUCATION_PROGRAM").param("category", "WEB_MOBILE_IT")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(as(verified, get("/api/competitions/" + id)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.activityTypeName").value("교육/프로그램"));
    }

    @ParameterizedTest
    @CsvSource({"INDIVIDUAL, false", "TEAM, true", "BOTH, true", ","})
    void participationTypeIsStoredOnCreationAndDecidesIsTeam(String type, Boolean isTeam) throws Exception {
        String value = type == null ? "null" : "\"" + type + "\"";
        assertParticipation(send(post(PATH), participationBody(value)).andExpect(status().isCreated()), type, isTeam);
    }

    @Test
    void updateChangesParticipationTypeOnlyWhenItIsSent() throws Exception {
        String omitted = creationBody("PUBLISHED", "null");
        assertParticipation(send(post(PATH), omitted).andExpect(status().isCreated()), null, null);
        String path = PATH + "/" + competitions.findAll().getFirst().getId();

        assertParticipation(send(put(path), participationBody("\"BOTH\"")).andExpect(status().isOk()), "BOTH", true);
        assertParticipation(send(put(path), omitted).andExpect(status().isOk()), "BOTH", true);
        assertParticipation(send(put(path), participationBody("null")).andExpect(status().isOk()), "BOTH", true);
        assertParticipation(send(put(path), participationBody("\"INDIVIDUAL\"")).andExpect(status().isOk()),
                "INDIVIDUAL", false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"SOLO\"", "\"team\"", "\"\""})
    void invalidParticipationTypeIsRejectedWithoutWrites(String invalid) throws Exception {
        send(post(PATH), participationBody(invalid)).andExpect(status().isBadRequest());
        assertThat(competitions.count()).isZero();

        ResultActions created = send(post(PATH), participationBody("\"TEAM\"")).andExpect(status().isCreated());
        send(put(PATH + "/" + competitions.findAll().getFirst().getId()), participationBody(invalid))
                .andExpect(status().isBadRequest());
        assertParticipation(created, "TEAM", true);
    }

    @Test
    void creationPostIsImmediatelyListedWithAdminFieldsAndUrlsWithoutIncrementingViews() throws Exception {
        mvc.perform(as(admin, post(PATH)).contentType(MediaType.APPLICATION_JSON).content("""
                {"title":"관리자 생성", "category":"WEB_MOBILE_IT", "summary":"소개",
                 "targetParticipants":"대학생", "publicationStatus":"DRAFT", "applicationEndAt":"2099-01-01T00:00:00Z",
                 "urls":[{"type":"RECRUITMENT","url":"https://example.com/created-post","primary":true}]}
                """))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.activityType").value("COMPETITION"))
                .andExpect(jsonPath("$.activityTypeName").value("공모전"))
                .andExpect(jsonPath("$.registrationSource").value("ADMIN"));
        Competition created = competitions.findAll().getFirst();
        assertThat(created.getActivityType()).isEqualTo(Competition.ActivityType.COMPETITION);
        mvc.perform(as(admin, get(PATH)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.page").value(0)).andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.competitions[0].id").value(created.getId()))
                .andExpect(jsonPath("$.competitions[0].publicationStatus").value("DRAFT"))
                // DRAFT 등록은 다른 경로와 같이 검토 대기다(공개는 /review 승인으로만).
                .andExpect(jsonPath("$.competitions[0].verificationStatus").value("MANUAL_REVIEW_PENDING"))
                .andExpect(jsonPath("$.competitions[0].verifiedAt").value(nullValue()))
                .andExpect(jsonPath("$.competitions[0].registrationSource").value("ADMIN"))
                .andExpect(jsonPath("$.competitions[0].targetParticipants").value("대학생"))
                .andExpect(jsonPath("$.competitions[0].urls[0].url").value("https://example.com/created-post"));
        assertThat(competitions.findById(created.getId()).orElseThrow().getViewCount()).isZero();
        mvc.perform(as(verified, get("/api/competitions")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(as(verified, get("/api/competitions/" + created.getId()))).andExpect(status().isNotFound());
    }

    @ParameterizedTest
    @EnumSource(Competition.VerificationStatus.class)
    void retiredVerificationInputCannotOverrideServerAssignedStatusOrCreationLog(Competition.VerificationStatus state) throws Exception {
        mvc.perform(as(admin, post(PATH)).contentType(MediaType.APPLICATION_JSON)
                        .content(creationBody("DRAFT", "\"" + state.name() + "\"")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.verificationStatus").value("MANUAL_REVIEW_PENDING"))
                .andExpect(jsonPath("$.verifiedAt").value(nullValue()));

        Competition stored = competitions.findAll().getFirst();
        assertThat(stored.getVerificationStatus()).isEqualTo(Competition.VerificationStatus.MANUAL_REVIEW_PENDING);
        assertThat(stored.getVerifiedAt()).isNull();
        assertThat(stored.getVerifiedByUser()).isNull();
        CompetitionVerificationLog log = logs.findAll().getFirst();
        assertThat(log.getFromStatus()).isNull();
        assertThat(log.getToStatus()).isEqualTo(Competition.VerificationStatus.MANUAL_REVIEW_PENDING);
        assertThat(log.getVerificationMethod()).isEqualTo(CompetitionVerificationLog.Method.ADMIN_REVIEW);
        assertThat(log.getActorUser().getId()).isEqualTo(admin.getId());
        assertThat(log.getReason()).isEqualTo(CompetitionVerificationLog.ADMIN_CREATION_REASON);
        mvc.perform(as(otherAdmin, get(PATH)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.competitions[0].id").value(stored.getId()))
                .andExpect(jsonPath("$.competitions[0].verificationStatus").value("MANUAL_REVIEW_PENDING"));
        mvc.perform(as(unverified, get("/api/competitions")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
    }

    @ParameterizedTest
    @EnumSource(Competition.PublicationStatus.class)
    void adminCreationWaitsForReviewOnlyAsDraftAndKeepsExistingVisibility(Competition.PublicationStatus state) throws Exception {
        mvc.perform(as(admin, post(PATH)).contentType(MediaType.APPLICATION_JSON)
                        .content(creationBody(state.name(), "\"UNVERIFIED\"")))
                .andExpect(status().isCreated());
        Competition created = competitions.findAll().getFirst();
        mvc.perform(as(admin, get(PATH).param("publicationStatus", state.name())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.competitions[0].verificationStatus").value(
                        state == Competition.PublicationStatus.DRAFT ? "MANUAL_REVIEW_PENDING" : "MANUALLY_VERIFIED"));
        mvc.perform(as(admin, get(PATH)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements")
                        .value(state == Competition.PublicationStatus.ARCHIVED ? 0 : 1));
        mvc.perform(as(verified, get("/api/competitions")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements")
                        .value(state == Competition.PublicationStatus.PUBLISHED ? 1 : 0));
        mvc.perform(as(verified, get("/api/competitions/" + created.getId())))
                .andExpect(state == Competition.PublicationStatus.PUBLISHED ? status().isOk() : status().isNotFound());
    }

    @Test
    void explicitNullKeepsLegacyVerifiedDefault() throws Exception {
        mvc.perform(as(admin, post(PATH)).contentType(MediaType.APPLICATION_JSON).content(creationBody("PUBLISHED", "null")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.verificationStatus").value("MANUALLY_VERIFIED"))
                .andExpect(jsonPath("$.verifiedAt").isNotEmpty());
        assertThat(competitions.findAll().getFirst().getVerifiedByUser().getId()).isEqualTo(admin.getId());
        assertThat(logs.findAll().getFirst().getToStatus()).isEqualTo(Competition.VerificationStatus.MANUALLY_VERIFIED);
    }

    @Test
    void creationAndUpdateAcceptMissingDeadline() throws Exception {
        String valid = creationBody("DRAFT", "null");
        String missing = valid.replace("\"applicationEndAt\":\"2099-01-01T00:00:00Z\",", "");
        String nullDeadline = valid.replace("\"applicationEndAt\":\"2099-01-01T00:00:00Z\"", "\"applicationEndAt\":null");
        mvc.perform(as(admin, post(PATH)).contentType(MediaType.APPLICATION_JSON).content(missing))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.applicationEndAt").value(nullValue()));
        Long id = competitions.findAll().getFirst().getId();

        mvc.perform(as(admin, put(PATH + "/" + id)).contentType(MediaType.APPLICATION_JSON).content(valid))
                .andExpect(status().isOk());
        assertThat(competitions.findById(id).orElseThrow().getApplicationEndAt())
                .isEqualTo(Instant.parse("2099-01-01T00:00:00Z"));
        mvc.perform(as(admin, put(PATH + "/" + id)).contentType(MediaType.APPLICATION_JSON).content(nullDeadline))
                .andExpect(status().isOk());
        assertThat(competitions.findById(id).orElseThrow().getApplicationEndAt()).isNull();
    }

    @Test
    void existingFieldValidationStillRejectsWithoutPartialWrites() throws Exception {
        String valid = creationBody("DRAFT", "\"UNVERIFIED\"");
        for (String body : List.of(
                valid.replace("상태 선택", " "),
                valid.replace("\"WEB_MOBILE_IT\"", "null"),
                valid.replace("\"summary\":\"소개\"", "\"summary\":\"\""),
                valid.replace("https://example.com/verification-create", "not-a-url"),
                valid.replace("\"primary\":true", "\"primary\":false"),
                valid.replace("\"publicationStatus\":\"DRAFT\"", "\"publicationStatus\":null"),
                valid.replace("2099-01-01T00:00:00Z", "2026-10-23T12:00:00Z").replace("\"summary\":\"소개\"", "\"summary\":\"소개\",\"applicationStartAt\":\"2026-10-24T12:00:00Z\""))) {
            mvc.perform(as(admin, post(PATH)).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
            assertThat(competitions.count()).isZero();
            assertThat(urls.count()).isZero();
            assertThat(logs.count()).isZero();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"NOT_A_STATUS\"", "123", "true", "[]", "{\"status\":\"UNVERIFIED\"}"})
    void retiredInputIsIgnoredRegardlessOfItsValueOrJsonType(String value) throws Exception {
        mvc.perform(as(admin, post(PATH)).contentType(MediaType.APPLICATION_JSON).content(creationBody("PUBLISHED", value)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.verificationStatus").value("MANUALLY_VERIFIED"));
        assertThat(competitions.findAll()).hasSize(1).allSatisfy(c -> {
            assertThat(c.getVerificationStatus()).isEqualTo(Competition.VerificationStatus.MANUALLY_VERIFIED);
            assertThat(c.getVerifiedByUser().getId()).isEqualTo(admin.getId());
        });
        assertThat(logs.findAll()).hasSize(1).allSatisfy(log ->
                assertThat(log.getToStatus()).isEqualTo(Competition.VerificationStatus.MANUALLY_VERIFIED));
    }

    @Test
    void retiredVerificationInputDoesNotRelaxCreationAuthorization() throws Exception {
        String body = creationBody("DRAFT", "\"UNVERIFIED\"");
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());
        for (User student : List.of(verified, unverified)) {
            mvc.perform(as(student, post(PATH)).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isForbidden());
        }
        String oldToken = jwt.generateAccessToken(admin);
        ReflectionTestUtils.setField(admin, "role", User.Role.STUDENT);
        users.saveAndFlush(admin);
        mvc.perform(withToken(oldToken, post(PATH)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        assertThat(competitions.count()).isZero();
        assertThat(logs.count()).isZero();
    }

    @Test
    void legacyUnverifiedCreationIsUnchangedByEditingAndBecomesVerifiedOnlyThroughReview() throws Exception {
        // 수정만으로는 기존 검증 상태를 바꾸지 않는다. 공개는 /review 승인으로만 하며, 승인하면 수동 검증으로 기록된다.
        Competition created = competitions.saveAndFlush(Competition.create("기존 미인증 등록", Competition.Category.WEB_MOBILE_IT,
                "주최", "대학생", "기존 소개", null, null, Competition.PublicationStatus.DRAFT,
                Competition.VerificationStatus.UNVERIFIED, null));
        logs.saveAndFlush(CompetitionVerificationLog.createAdminReviewLog(created, null,
                Competition.VerificationStatus.UNVERIFIED, admin, CompetitionVerificationLog.ADMIN_CREATION_REASON));
        service.updateByAdmin(otherAdmin.getId(), created.getId(), request("수정", Competition.Category.ETC, Competition.PublicationStatus.DRAFT));
        mvc.perform(as(admin, get(PATH))).andExpect(status().isOk())
                .andExpect(jsonPath("$.competitions[0].verificationStatus").value("UNVERIFIED"))
                .andExpect(jsonPath("$.competitions[0].verifiedAt").value(nullValue()));
        assertThat(logs.count()).isEqualTo(1);

        approve(otherAdmin, created.getId());
        mvc.perform(as(admin, get(PATH))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.competitions[0].publicationStatus").value("PUBLISHED"))
                .andExpect(jsonPath("$.competitions[0].verificationStatus").value("MANUALLY_VERIFIED"))
                .andExpect(jsonPath("$.competitions[0].registrationSource").value("ADMIN"));
        assertThat(competitions.findById(created.getId()).orElseThrow().getVerifiedByUser().getId()).isEqualTo(otherAdmin.getId());
        // 생성 로그(최초)는 그대로 두고 검토 로그가 추가된다. 출처 판별은 최초 로그로 계속 ADMIN이다.
        assertThat(logs.count()).isEqualTo(2);
        service.deleteByAdmin(otherAdmin.getId(), created.getId());
        mvc.perform(as(admin, get(PATH).param("publicationStatus", "ARCHIVED")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void samplesKeepTheirPreviousVerifiedDefaultAndCreationLogs() {
        var seeded = seeds.seedSamples(admin.getId());
        assertThat(seeded.createdCount()).isPositive();
        assertThat(competitions.findAll()).allSatisfy(competition -> {
            assertThat(competition.getVerificationStatus()).isEqualTo(Competition.VerificationStatus.MANUALLY_VERIFIED);
            assertThat(competition.getVerifiedAt()).isNotNull();
            assertThat(competition.getVerifiedByUser().getId()).isEqualTo(admin.getId());
        });
        assertThat(logs.findAll()).hasSize(seeded.createdCount()).allSatisfy(log -> {
            assertThat(log.getToStatus()).isEqualTo(Competition.VerificationStatus.MANUALLY_VERIFIED);
            assertThat(log.getActorUser().getId()).isEqualTo(admin.getId());
        });
        var listed = service.getAdminCompetitions(admin.getId(),
                new com.giut.server.competition.dto.request.AdminCompetitionSearchRequest(0, 20, null, null, null, null));
        assertThat(listed.competitions()).hasSize(seeded.createdCount())
                .allSatisfy(item -> assertThat(item.registrationSource()).isEqualTo(CompetitionRegistrationSource.ADMIN));
    }

    @ParameterizedTest
    @EnumSource(Competition.PublicationStatus.class)
    void defaultExcludesArchivedAndExplicitFilterSelectsEachState(Competition.PublicationStatus state) throws Exception {
        AdminCompetitionResponse created = create(admin, "상태별", Competition.Category.WEB_MOBILE_IT, state);
        int expected = state == Competition.PublicationStatus.ARCHIVED ? 0 : 1;
        mvc.perform(as(admin, get(PATH))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(expected));
        mvc.perform(as(admin, get(PATH).param("publicationStatus", state.name())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.competitions[0].id").value(created.id()));
        mvc.perform(as(admin, get(PATH).param("publicationStatus",
                        state == Competition.PublicationStatus.DRAFT ? "PUBLISHED" : "DRAFT")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.competitions").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"MISSING", "FROM", "METHOD", "ACTOR", "REASON"})
    void manualVerificationOrIncompleteAdminEvidenceIsListedAsUnknown(String missing) throws Exception {
        Competition target = competitions.saveAndFlush(Competition.create("출처 미확인", Competition.Category.ETC,
                "주최", null, "소개", null, null, Competition.PublicationStatus.PUBLISHED,
                Competition.VerificationStatus.MANUALLY_VERIFIED, admin));
        if (!"MISSING".equals(missing)) {
            CompetitionVerificationLog log = CompetitionVerificationLog.createAdminReviewLog(target, null,
                    Competition.VerificationStatus.MANUALLY_VERIFIED, admin, CompetitionVerificationLog.ADMIN_CREATION_REASON);
            switch (missing) {
                case "FROM" -> ReflectionTestUtils.setField(log, "fromStatus", Competition.VerificationStatus.UNVERIFIED);
                case "METHOD" -> ReflectionTestUtils.setField(log, "verificationMethod", CompetitionVerificationLog.Method.AUTO_EXTRACTION);
                case "ACTOR" -> ReflectionTestUtils.setField(log, "actorUser", null);
                case "REASON" -> ReflectionTestUtils.setField(log, "reason", "관리자 검토 완료");
            }
            logs.saveAndFlush(log);
        }
        mvc.perform(as(admin, get(PATH))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.competitions[0].id").value(target.getId()))
                .andExpect(jsonPath("$.competitions[0].registrationSource").value("UNKNOWN"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"FROM", "METHOD", "ACTOR", "REASON"})
    void incompleteAiEvidenceIsListedAsUnknown(String broken) throws Exception {
        Competition target = competitions.saveAndFlush(Competition.create("AI 출처 미확인", Competition.Category.ETC,
                "주최", null, "소개", null, null, Competition.PublicationStatus.PUBLISHED,
                Competition.VerificationStatus.AUTO_VERIFIED, null));
        CompetitionVerificationLog log = CompetitionVerificationLog.createAiVerificationLog(target);
        switch (broken) {
            case "FROM" -> ReflectionTestUtils.setField(log, "fromStatus", Competition.VerificationStatus.UNVERIFIED);
            case "METHOD" -> ReflectionTestUtils.setField(log, "verificationMethod", CompetitionVerificationLog.Method.SOURCE_TRUST);
            case "ACTOR" -> ReflectionTestUtils.setField(log, "actorUser", admin);
            case "REASON" -> ReflectionTestUtils.setField(log, "reason", "AI 재검증");
        }
        logs.saveAndFlush(log);
        mvc.perform(as(admin, get(PATH))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.competitions[0].registrationSource").value("UNKNOWN"));
    }

    @Test
    void aiCreatedCompetitionWaitsForAdminReviewBeforeBecomingPublic() throws Exception {
        AdminCompetitionResponse created = service.createByAi(aiRequest("https://example.com/ai/draft"));
        assertThat(created.registrationSource()).isEqualTo(CompetitionRegistrationSource.AI);
        assertThat(created.publicationStatus()).isEqualTo(Competition.PublicationStatus.DRAFT);
        assertThat(created.verificationStatus()).isEqualTo(Competition.VerificationStatus.MANUAL_REVIEW_PENDING);
        CompetitionVerificationLog log = logs.findAll().getFirst();
        assertThat(log.getReason()).isEqualTo(CompetitionVerificationLog.AI_CREATION_REASON);
        assertThat(log.getToStatus()).isEqualTo(Competition.VerificationStatus.MANUAL_REVIEW_PENDING);
        mvc.perform(as(admin, get(PATH).param("verificationStatus", "MANUAL_REVIEW_PENDING"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.competitions[0].id").value(created.id()))
                .andExpect(jsonPath("$.competitions[0].publicationStatus").value("DRAFT"))
                .andExpect(jsonPath("$.competitions[0].registrationSource").value("AI"));
        // 승인 전에는 일반 회원에게 보이지 않는다.
        mvc.perform(as(verified, get("/api/competitions")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(as(verified, get("/api/competitions/" + created.id()))).andExpect(status().isNotFound());

        // 수정 API로 공개 상태를 올려 검토를 건너뛸 수 없다. DRAFT 유지 수정은 된다.
        assertThatThrownBy(() -> service.updateByAdmin(admin.getId(), created.id(),
                request("AI 우회", Competition.Category.ETC, Competition.PublicationStatus.PUBLISHED)))
                .isInstanceOf(ConflictException.class);
        AdminCompetitionResponse edited = service.updateByAdmin(admin.getId(), created.id(),
                request("AI 수정", Competition.Category.ETC, Competition.PublicationStatus.DRAFT));
        assertThat(edited.publicationStatus()).isEqualTo(Competition.PublicationStatus.DRAFT);
        assertThat(edited.verificationStatus()).isEqualTo(Competition.VerificationStatus.MANUAL_REVIEW_PENDING);

        AdminCompetitionResponse approved = approve(admin, created.id());
        assertThat(approved.publicationStatus()).isEqualTo(Competition.PublicationStatus.PUBLISHED);
        assertThat(approved.verificationStatus()).isEqualTo(Competition.VerificationStatus.MANUALLY_VERIFIED);
        assertThat(approved.registrationSource()).isEqualTo(CompetitionRegistrationSource.AI);
        mvc.perform(as(verified, get("/api/competitions")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        // 이미 공개된 건은 다시 검토하지 않는다.
        assertThatThrownBy(() -> approve(admin, created.id())).isInstanceOf(ConflictException.class);
    }

    @Test
    void reviewRejectsAiCompetitionWithReasonAndKeepsItHidden() {
        AdminCompetitionResponse created = service.createByAi(aiRequest("https://example.com/ai/reject"));
        assertThatThrownBy(() -> service.reviewSubmission(admin.getId(), created.id(),
                new ReviewCompetitionSubmissionRequest(ReviewCompetitionSubmissionRequest.Decision.REJECT, " ")))
                .isInstanceOf(IllegalArgumentException.class);

        AdminCompetitionResponse rejected = service.reviewSubmission(admin.getId(), created.id(),
                new ReviewCompetitionSubmissionRequest(ReviewCompetitionSubmissionRequest.Decision.REJECT, "공모전 공고가 아님"));

        assertThat(rejected.publicationStatus()).isEqualTo(Competition.PublicationStatus.REJECTED);
        assertThat(rejected.verificationStatus()).isEqualTo(Competition.VerificationStatus.REJECTED);
        assertThat(rejected.registrationSource()).isEqualTo(CompetitionRegistrationSource.AI);
        assertThat(logs.findAll()).extracting(CompetitionVerificationLog::getReason).contains("공모전 공고가 아님");

        // 반려는 최종 결정이다. 수정 API로 DRAFT로 되돌려 다시 검토받거나 바로 공개할 수 없고, 다시 검토할 수도 없다.
        for (Competition.PublicationStatus target : List.of(Competition.PublicationStatus.DRAFT, Competition.PublicationStatus.PUBLISHED)) {
            assertThatThrownBy(() -> service.updateByAdmin(admin.getId(), created.id(),
                    request("반려 되돌리기", Competition.Category.ETC, target)))
                    .isInstanceOf(ConflictException.class);
        }
        assertThatThrownBy(() -> approve(admin, created.id())).isInstanceOf(ConflictException.class);
        Competition stored = competitions.findById(created.id()).orElseThrow();
        assertThat(stored.getPublicationStatus()).isEqualTo(Competition.PublicationStatus.REJECTED);
        assertThat(stored.getVerificationStatus()).isEqualTo(Competition.VerificationStatus.REJECTED);
        // 반려 상태를 유지한 내용 수정과 보관(삭제)은 된다.
        assertThat(service.updateByAdmin(admin.getId(), created.id(),
                request("반려 유지 수정", Competition.Category.ETC, Competition.PublicationStatus.REJECTED)).title())
                .isEqualTo("반려 유지 수정");
        service.deleteByAdmin(admin.getId(), created.id());
        assertThat(competitions.findById(created.id()).orElseThrow().getPublicationStatus())
                .isEqualTo(Competition.PublicationStatus.ARCHIVED);
    }

    @Test
    void adminDraftCreationWaitsForReviewWhileDirectPublishIsTreatedAsTheAdminsOwnApproval() {
        AdminCompetitionResponse draft = create(admin, "관리자 초안", Competition.Category.ETC, Competition.PublicationStatus.DRAFT);
        AdminCompetitionResponse published = create(admin, "관리자 즉시 공개", Competition.Category.ETC,
                Competition.PublicationStatus.PUBLISHED);

        assertThat(draft.verificationStatus()).isEqualTo(Competition.VerificationStatus.MANUAL_REVIEW_PENDING);
        assertThat(published.verificationStatus()).isEqualTo(Competition.VerificationStatus.MANUALLY_VERIFIED);
        assertThat(approve(otherAdmin, draft.id()).publicationStatus()).isEqualTo(Competition.PublicationStatus.PUBLISHED);
        // 수정 API로는 공개 상태를 바꿀 수 없다(공개 건을 DRAFT로 내리기도 불가, 보관은 삭제 API). 상태를 유지한 내용 수정은 된다.
        assertThatThrownBy(() -> service.updateByAdmin(admin.getId(), published.id(),
                request("내림", Competition.Category.ETC, Competition.PublicationStatus.DRAFT)))
                .isInstanceOf(ConflictException.class);
        assertThat(service.updateByAdmin(admin.getId(), published.id(),
                request("공개 유지 수정", Competition.Category.ETC, Competition.PublicationStatus.PUBLISHED)).title())
                .isEqualTo("공개 유지 수정");
    }

    @Test
    void conflictingAdminAndAiCreationEvidenceIsListedAsUnknown() throws Exception {
        AdminCompetitionResponse created = create(admin, "상충 이력", Competition.Category.ETC, Competition.PublicationStatus.DRAFT);
        logs.saveAndFlush(CompetitionVerificationLog.createAiVerificationLog(competitions.findById(created.id()).orElseThrow()));
        mvc.perform(as(admin, get(PATH))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.competitions[0].registrationSource").value("UNKNOWN"));
        assertThat(approve(admin, created.id()).registrationSource())
                .isEqualTo(CompetitionRegistrationSource.UNKNOWN);
    }

    @Test
    void mixedSourcesOnOnePageAreResolvedPerCompetition() throws Exception {
        AdminCompetitionResponse byAdmin = create(admin, "관리자", Competition.Category.ETC, Competition.PublicationStatus.DRAFT);
        AdminCompetitionResponse byAi = service.createByAi(aiRequest("https://example.com/ai/mixed"));
        Competition legacy = competitions.saveAndFlush(Competition.create("레거시", Competition.Category.ETC,
                "주최", null, "소개", null, null, Competition.PublicationStatus.PUBLISHED,
                Competition.VerificationStatus.UNVERIFIED, null));
        AdminCompetitionResponse adminAfterLegacy = create(otherAdmin, "다른 관리자", Competition.Category.ETC,
                Competition.PublicationStatus.PUBLISHED);
        mvc.perform(as(admin, get(PATH))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(4))
                .andExpect(jsonPath("$.competitions[0].id").value(adminAfterLegacy.id()))
                .andExpect(jsonPath("$.competitions[0].registrationSource").value("ADMIN"))
                .andExpect(jsonPath("$.competitions[1].id").value(legacy.getId()))
                .andExpect(jsonPath("$.competitions[1].registrationSource").value("UNKNOWN"))
                .andExpect(jsonPath("$.competitions[2].id").value(byAi.id()))
                .andExpect(jsonPath("$.competitions[2].registrationSource").value("AI"))
                .andExpect(jsonPath("$.competitions[3].id").value(byAdmin.id()))
                .andExpect(jsonPath("$.competitions[3].registrationSource").value("ADMIN"));
        // AI 등록은 승인 전이라 공개 목록에 없다(관리자 즉시 공개 건과 마감일 없는 레거시 공개 건만 보인다).
        mvc.perform(as(verified, get("/api/competitions"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test
    void bothAdminsCreationAndSeedCreationRemainVisibleEvenIfCreatorRoleChanges() throws Exception {
        create(admin, "내 등록", Competition.Category.ETC, Competition.PublicationStatus.PUBLISHED);
        create(otherAdmin, "다른 관리자 등록", Competition.Category.ETC, Competition.PublicationStatus.DRAFT);
        var seeded = seeds.seedSamples(otherAdmin.getId());
        assertThat(seeded.createdCount()).isPositive();
        ReflectionTestUtils.setField(otherAdmin, "role", User.Role.STUDENT);
        users.saveAndFlush(otherAdmin);
        mvc.perform(as(admin, get(PATH).param("size", "1")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(seeded.createdCount() + 2));
    }

    @Test
    void duplicateCreationLogsDoNotDuplicatePagesAndUrlsStayWithTheirCompetition() throws Exception {
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            var created = create(i % 2 == 0 ? admin : otherAdmin, "중복 이력 " + i,
                    Competition.Category.WEB_MOBILE_IT, Competition.PublicationStatus.DRAFT);
            ids.add(created.id());
            Competition target = competitions.findById(created.id()).orElseThrow();
            logs.saveAndFlush(CompetitionVerificationLog.createAdminReviewLog(target, null,
                    Competition.VerificationStatus.MANUALLY_VERIFIED, admin, CompetitionVerificationLog.ADMIN_CREATION_REASON));
        }
        Collections.reverse(ids);
        var first = mvc.perform(as(admin, get(PATH)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(12))
                .andExpect(jsonPath("$.totalPages").value(2)).andExpect(jsonPath("$.hasNext").value(true))
                .andExpect(jsonPath("$.competitions.length()").value(10));
        for (int i = 0; i < 10; i++) {
            first.andExpect(jsonPath("$.competitions[" + i + "].id").value(ids.get(i)))
                    .andExpect(jsonPath("$.competitions[" + i + "].registrationSource").value("ADMIN"))
                    .andExpect(jsonPath("$.competitions[" + i + "].urls.length()").value(1))
                    .andExpect(jsonPath("$.competitions[" + i + "].urls[0].url").value("https://example.com/created/" + (12 - i)));
        }
        mvc.perform(as(admin, get(PATH).param("page", "1")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(12))
                .andExpect(jsonPath("$.hasNext").value(false)).andExpect(jsonPath("$.competitions.length()").value(2))
                .andExpect(jsonPath("$.competitions[0].id").value(ids.get(10)));
        mvc.perform(as(admin, get(PATH).param("page", "2")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(12))
                .andExpect(jsonPath("$.competitions").isEmpty());
        // page × size가 정수 범위 안인 가장 큰 페이지
        mvc.perform(as(admin, get(PATH).param("size", "20").param("page", "107374182")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(12))
                .andExpect(jsonPath("$.competitions").isEmpty());
    }

    @Test
    void adminKeywordTreatsLikeMetacharactersAsLiteral() throws Exception {
        for (String keyword : List.of("100%", "A_B", "느낌!", "경로\\파일")) {
            var match = create(admin, "제목 " + keyword, Competition.Category.ETC, Competition.PublicationStatus.DRAFT);
            create(admin, "제목 1000 A0B 느낌표 경로파일", Competition.Category.ETC, Competition.PublicationStatus.DRAFT);
            mvc.perform(as(admin, get(PATH).param("keyword", keyword)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.competitions[0].id").value(match.id()));
            logs.deleteAll();
            urls.deleteAll();
            competitions.deleteAll();
        }
    }

    @Test
    void keywordCategoryAndPublicationStatusCombineAsAndConditions() throws Exception {
        var match = create(admin, " 데이터 공모전 ", Competition.Category.WEB_MOBILE_IT, Competition.PublicationStatus.DRAFT);
        create(admin, "다른 이름", Competition.Category.WEB_MOBILE_IT, Competition.PublicationStatus.DRAFT);
        create(admin, "데이터", Competition.Category.ETC, Competition.PublicationStatus.DRAFT);
        create(admin, "데이터", Competition.Category.WEB_MOBILE_IT, Competition.PublicationStatus.PUBLISHED);
        mvc.perform(as(admin, get(PATH).param("keyword", " 데이터 ").param("category", "WEB_MOBILE_IT")
                        .param("publicationStatus", "DRAFT")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.competitions[0].id").value(match.id()));
        mvc.perform(as(admin, get(PATH).param("keyword", " 검색주최 ")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(4));
        mvc.perform(as(admin, get(PATH).param("keyword", "   ")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(4));
    }

    @Test
    void closedFilterUsesPublicListDeadlineAndCombinesWithPublicationStatus() throws Exception {
        Instant now = Instant.now();
        Long expired = createWithPeriod(Competition.PublicationStatus.PUBLISHED, null, now.minusSeconds(60));
        Long expiredDraft = createWithPeriod(Competition.PublicationStatus.DRAFT, null, now.minusSeconds(60));
        Long open = createWithPeriod(Competition.PublicationStatus.PUBLISHED, null, now.plusSeconds(3600));
        Long upcoming = createWithPeriod(Competition.PublicationStatus.PUBLISHED, now.plusSeconds(3600), now.plusSeconds(7200));
        Long noDeadline = createWithPeriod(Competition.PublicationStatus.PUBLISHED, null, null);

        assertThat(listedIds(get(PATH))).containsExactly(noDeadline, upcoming, open, expiredDraft, expired);
        assertThat(listedIds(get(PATH).param("closed", "true"))).containsExactly(expiredDraft, expired);
        assertThat(listedIds(get(PATH).param("closed", "true").param("publicationStatus", "PUBLISHED")))
                .containsExactly(expired);
        assertThat(listedIds(get(PATH).param("closed", "false").param("publicationStatus", "PUBLISHED")))
                .containsExactly(noDeadline, upcoming, open)
                .containsExactlyInAnyOrderElementsOf(listedIds(get("/api/competitions")));
    }

    @Test
    void currentStateAndUrlsAreReturnedAfterUpdatesPublishingAndArchiving() throws Exception {
        var created = create(admin, "처음", Competition.Category.ETC, Competition.PublicationStatus.DRAFT);
        assertThat(service.updateByAdmin(otherAdmin.getId(), created.id(),
                request("수정", Competition.Category.ETC, Competition.PublicationStatus.DRAFT)).registrationSource())
                .isEqualTo(CompetitionRegistrationSource.ADMIN);
        assertThat(approve(otherAdmin, created.id()).registrationSource())
                .isEqualTo(CompetitionRegistrationSource.ADMIN);
        mvc.perform(as(admin, get(PATH))).andExpect(status().isOk())
                .andExpect(jsonPath("$.competitions[0].title").value("수정"))
                .andExpect(jsonPath("$.competitions[0].publicationStatus").value("PUBLISHED"))
                .andExpect(jsonPath("$.competitions[0].urls[0].url").value("https://example.com/created/2"));
        service.deleteByAdmin(otherAdmin.getId(), created.id());
        mvc.perform(as(admin, get(PATH))).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(as(admin, get(PATH).param("publicationStatus", "ARCHIVED")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(as(verified, get("/api/competitions"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void anonymousAndOrdinaryUsersCannotReadAdminFields() throws Exception {
        create(admin, "권한", Competition.Category.ETC, Competition.PublicationStatus.DRAFT);
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        for (User student : List.of(verified, unverified)) {
            mvc.perform(as(student, get(PATH))).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.competitions").doesNotExist());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"STUDENT", "SUSPENDED", "DELETED"})
    void staleAdminJwtDoesNotBypassCurrentDatabaseAuthorization(String changed) throws Exception {
        String oldToken = jwt.generateAccessToken(admin);
        if ("STUDENT".equals(changed)) ReflectionTestUtils.setField(admin, "role", User.Role.STUDENT);
        else ReflectionTestUtils.setField(admin, "status", User.Status.valueOf(changed));
        users.saveAndFlush(admin);
        mvc.perform(withToken(oldToken, get(PATH))).andExpect(status().isForbidden());
    }

    @Test
    void emptyListAndInvalidParametersPreserveExistingValidationConventions() throws Exception {
        mvc.perform(as(admin, get(PATH))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0)).andExpect(jsonPath("$.competitions").isEmpty());
        for (String[] param : List.of(new String[]{"page", "-1"}, new String[]{"page", "abc"},
                new String[]{"size", "0"}, new String[]{"size", "21"}, new String[]{"keyword", "x".repeat(101)},
                new String[]{"category", "INVALID"}, new String[]{"publicationStatus", "INVALID"},
                new String[]{"closed", "INVALID"})) {
            mvc.perform(as(admin, get(PATH).param(param[0], param[1]))).andExpect(status().isBadRequest());
        }
        for (var tooLarge : List.of(get(PATH).param("page", "2147483647"),
                get(PATH).param("size", "20").param("page", "107374183"))) {
            mvc.perform(as(admin, tooLarge)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("요청한 페이지가 너무 큽니다."));
        }
    }

    /** 등록·수정 응답과, DB에서 다시 읽은 관리자 목록이 모두 같은 값인지 본다. 값이 없어도 필드는 null로 나와야 한다. */
    private void assertParticipation(ResultActions saved, String type, Boolean isTeam) throws Exception {
        saved.andExpect(jsonPath("$.participationType").value(type)).andExpect(jsonPath("$.isTeam").value(isTeam));
        mvc.perform(as(admin, get(PATH))).andExpect(status().isOk())
                .andExpect(jsonPath("$.competitions[0].participationType").value(type))
                .andExpect(jsonPath("$.competitions[0].isTeam").value(isTeam));
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(as(admin, request).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String participationBody(String participationJson) {
        return creationBody("PUBLISHED", "null").replaceFirst("\\{", "{\"participationType\":" + participationJson + ",");
    }

    private String creationBody(String publicationStatus, String verificationJson) {
        return "{\"title\":\"상태 선택\",\"category\":\"WEB_MOBILE_IT\",\"summary\":\"소개\","
                + "\"applicationEndAt\":\"2099-01-01T00:00:00Z\",\"publicationStatus\":\"" + publicationStatus + "\",\"verificationStatus\":" + verificationJson + ","
                + "\"urls\":[{\"type\":\"RECRUITMENT\",\"url\":\"https://example.com/verification-create\",\"primary\":true}]}";
    }

    private AdminCompetitionResponse create(User creator, String title, Competition.Category category, Competition.PublicationStatus state) {
        return service.createByAdmin(creator.getId(), CreateCompetitionRequest.from(request(title, category, state)));
    }

    private UpsertCompetitionRequest request(String title, Competition.Category category, Competition.PublicationStatus state) {
        return new UpsertCompetitionRequest(title, category, "검색주최", "대학생", "소개", null, Instant.parse("2099-01-01T00:00:00Z"), state,
                List.of(new CompetitionUrlRequest(CompetitionUrl.Type.RECRUITMENT,
                        "https://example.com/created/" + (++urlSequence), true)));
    }

    private Long createWithPeriod(Competition.PublicationStatus state, Instant startAt, Instant endAt) {
        return service.createByAdmin(admin.getId(), CreateCompetitionRequest.from(new UpsertCompetitionRequest(
                "마감 필터", Competition.Category.ETC, "검색주최", "대학생", "소개", startAt, endAt, state,
                List.of(new CompetitionUrlRequest(CompetitionUrl.Type.RECRUITMENT,
                        "https://example.com/created/" + (++urlSequence), true))))).id();
    }

    private List<Long> listedIds(MockHttpServletRequestBuilder request) throws Exception {
        String body = mvc.perform(as(admin, request)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<Number> ids = JsonPath.read(body, "$.competitions[*].id");
        return ids.stream().map(Number::longValue).toList();
    }

    private AiCompetitionRequest aiRequest(String url) {
        return new AiCompetitionRequest("AI 공고", List.of(Competition.Category.AI_DATA), "주최", AiTargetParticipants.ALL,
                "AI 소개", Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2099-01-01T00:00:00Z"),
                List.of(new CompetitionUrlRequest(CompetitionUrl.Type.OFFICIAL, url, true)),
                AiActivityType.HACKATHON, null, null, null, null);
    }

    private MockHttpServletRequestBuilder as(User actor, MockHttpServletRequestBuilder request) {
        return withToken(jwt.generateAccessToken(actor), request);
    }

    private MockHttpServletRequestBuilder withToken(String token, MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + token).with(servletRequest -> {
            servletRequest.setServletPath(servletRequest.getRequestURI());
            return servletRequest;
        });
    }

    private AdminCompetitionResponse approve(User reviewer, Long competitionId) {
        return service.reviewSubmission(reviewer.getId(), competitionId,
                new ReviewCompetitionSubmissionRequest(ReviewCompetitionSubmissionRequest.Decision.APPROVE, null));
    }
}
