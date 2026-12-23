package com.giut.server.competition.service;

import com.giut.server.auth.security.JwtProvider;
import com.giut.server.competition.dto.request.CompetitionSubmissionForm;
import com.giut.server.competition.dto.request.CompetitionUrlRequest;
import com.giut.server.competition.dto.request.CompetitionSubmissionRequest;
import com.giut.server.competition.dto.response.CompetitionSubmissionResponse;
import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.entity.CompetitionUrl;
import com.giut.server.competition.repository.CompetitionRepository;
import com.giut.server.competition.repository.CompetitionUrlRepository;
import com.giut.server.competition.repository.CompetitionVerificationLogRepository;
import com.giut.server.competition.util.PublicCompetitionSource;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_competition_submissions;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "logging.level.org.hibernate.SQL=OFF", "logging.level.org.hibernate.orm.jdbc.bind=OFF"
})
class CompetitionSubmissionPersistenceTest {
    private static final String COMPETITIONS = "/api/competitions";
    private static final String EXTRACTIONS = COMPETITIONS + "/extractions";
    private static final String SUBMISSIONS = COMPETITIONS + "/submissions";
    private static final String ADMIN = "/api/admin/competitions";
    private static final String SOURCE = "https://example.com/contest";
    private static final String FORM = """
            {"title":"학생 공모전","category":"WEB_MOBILE_IT","summary":"공고 설명",
             "activityType":"COMPETITION","applicationEndAt":"2099-01-01T00:00:00Z"}
            """;
    private static final String APPROVE = """
            {"decision":"APPROVE"}
            """;

    @Autowired private WebApplicationContext context;
    @Autowired private JwtProvider jwt;
    @Autowired private UserRepository users;
    @Autowired private CompetitionRepository competitions;
    @Autowired private CompetitionUrlRepository urls;
    @Autowired private CompetitionVerificationLogRepository logs;
    @Autowired private CompetitionSubmissionService submissions;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private PublicCompetitionSource publicSource;
    @MockitoBean private AiCompetitionExtractClient extractor;

    private MockMvc mvc;
    private User admin;
    private User member;
    private User unverified;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        admin = users.saveAndFlush(User.createAdmin("submit-admin@example.com", "hash", "관리자"));
        member = User.createOAuthUser("submit-member@example.com", "학생", User.OAuthProvider.KAKAO, "submit-member");
        member.verifyUniversityEmail("submit-member@uos.ac.kr");
        member = users.saveAndFlush(member);
        unverified = users.saveAndFlush(User.createOAuthUser("submit-unverified@example.com", "미인증",
                User.OAuthProvider.KAKAO, "submit-unverified"));
    }

    @AfterEach
    void cleanUp() {
        logs.deleteAll();
        urls.deleteAll();
        competitions.deleteAll();
        users.deleteAll();
    }

    @Test
    void existingRecruitmentUrlReturnsOnlyLinkBeforeCheckingOrCallingAi() throws Exception {
        String existingForm = """
                {"title":"기존 공고","category":"WEB_MOBILE_IT","summary":"소개","publicationStatus":"PUBLISHED",
                 "applicationEndAt":"2099-01-01T00:00:00Z",
                 "urls":[{"type":"RECRUITMENT","url":"https://example.com/contest","primary":true}]}
                """;
        mvc.perform(json(post(ADMIN), admin, existingForm)).andExpect(status().isCreated());

        mvc.perform(json(post(EXTRACTIONS), member, """
                {"url":"https://EXAMPLE.COM:443/contest/"}
                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("EXISTS"))
                .andExpect(jsonPath("$.url").value(SOURCE))
                .andExpect(jsonPath("$.competitionId").value(competitions.findAll().getFirst().getId()))
                .andExpect(jsonPath("$.draft").doesNotExist())
                .andExpect(jsonPath("$.requiredInputs").doesNotExist());
        verifyNoInteractions(publicSource, extractor);
    }

    @Test
    void submittingAnOfficialLinkOfPublishedCompetitionReturnsThatCompetitionInsteadOfCreatingADraft() throws Exception {
        mvc.perform(json(post(ADMIN), admin, officialOwnerForm("PUBLISHED"))).andExpect(status().isCreated());
        long competitionId = competitions.findAll().getFirst().getId();

        mvc.perform(json(post(SUBMISSIONS), member, submission(draftWithOfficialLink())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("EXISTS"))
                .andExpect(jsonPath("$.url").value("https://official.example.com/contest"))
                .andExpect(jsonPath("$.competitionId").value(competitionId));
        assertThat(competitions.count()).isEqualTo(1);
    }

    @Test
    void submittingAnOfficialLinkOfUnpublishedCompetitionDoesNotExposeItsId() throws Exception {
        mvc.perform(json(post(ADMIN), admin, officialOwnerForm("DRAFT"))).andExpect(status().isCreated());

        mvc.perform(json(post(SUBMISSIONS), member, submission(draftWithOfficialLink())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("EXISTS"))
                .andExpect(jsonPath("$.url").value("https://official.example.com/contest"))
                .andExpect(jsonPath("$.competitionId").doesNotExist());
        assertThat(competitions.count()).isEqualTo(1);
    }

    @Test
    void memberFillsFieldsThenAdminApprovalIsRequiredToPublish() throws Exception {
        mvc.perform(json(post(SUBMISSIONS), member, submission("""
                {"title":"학생 공모전"}
                """)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.requiredInputs[*].field", hasItem("applicationEndAt")));
        assertThat(competitions.count()).isZero();

        String forgedForm = FORM.strip().replaceFirst("\\{",
                "{\"publicationStatus\":\"PUBLISHED\",\"verificationStatus\":\"MANUALLY_VERIFIED\",");
        mvc.perform(json(post(SUBMISSIONS), member, submission(forgedForm)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.publicationStatus").value("DRAFT"))
                .andExpect(jsonPath("$.verificationStatus").value("MANUAL_REVIEW_PENDING"));
        Long id = competitions.findAll().getFirst().getId();

        mvc.perform(json(post(SUBMISSIONS), member, """
                {"sourceUrl":"https://EXAMPLE.COM/contest/"}
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.url").value(SOURCE));
        mvc.perform(as(get(COMPETITIONS), member))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(as(get(COMPETITIONS + "/" + id), member)).andExpect(status().isNotFound());

        mvc.perform(as(get(ADMIN).param("verificationStatus", "MANUAL_REVIEW_PENDING"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.competitions[0].registrationSource").value("USER"))
                .andExpect(jsonPath("$.competitions[0].submittedByUserId").value(member.getId()))
                .andExpect(jsonPath("$.competitions[0].submissionSourceUrl").value(SOURCE));
        mvc.perform(json(patch(ADMIN + "/" + id + "/review"), member, APPROVE)).andExpect(status().isForbidden());
        // 별도 공개 API는 삭제됐다. 공개는 /review 승인으로만 한다.
        mvc.perform(as(patch(ADMIN + "/" + id + "/publish"), admin)).andExpect(status().isNotFound());
        mvc.perform(json(put(ADMIN + "/" + id), admin, """
                {"title":"우회 수정","category":"WEB_MOBILE_IT","summary":"소개","publicationStatus":"PUBLISHED",
                 "applicationEndAt":"2099-01-01T00:00:00Z",
                 "urls":[{"type":"SOURCE_ORIGINAL","url":"https://example.com/contest","primary":true}]}
                """)).andExpect(status().isConflict());

        mvc.perform(json(patch(ADMIN + "/" + id + "/review"), admin, APPROVE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.publicationStatus").value("PUBLISHED"))
                .andExpect(jsonPath("$.verificationStatus").value("MANUALLY_VERIFIED"))
                .andExpect(jsonPath("$.verifiedAt").isNotEmpty());
        mvc.perform(as(get(COMPETITIONS + "/" + id), member))
                .andExpect(status().isOk()).andExpect(jsonPath("$.verified").value(true));
        mvc.perform(json(patch(ADMIN + "/" + id + "/review"), admin, APPROVE)).andExpect(status().isConflict());
        assertThat(logs.findAll()).singleElement().satisfies(log -> {
            assertThat(log.getActorUser().getId()).isEqualTo(admin.getId());
            assertThat(log.getFromStatus()).isEqualTo(Competition.VerificationStatus.MANUAL_REVIEW_PENDING);
            assertThat(log.getToStatus()).isEqualTo(Competition.VerificationStatus.MANUALLY_VERIFIED);
        });
        verifyNoInteractions(extractor);
    }

    @ParameterizedTest
    @CsvSource({"true,TEAM", "false,INDIVIDUAL", ","})
    void submittedIsTeamIsStoredAsParticipationTypeAndShownToAdminAsReceived(Boolean isTeam, String stored)
            throws Exception {
        String form = isTeam == null ? FORM : FORM.strip().replaceFirst("\\{", "{\"isTeam\":" + isTeam + ",");
        mvc.perform(json(post(SUBMISSIONS), member, submission(form))).andExpect(status().isCreated());

        assertThat(jdbc.queryForObject("SELECT participation_type FROM competitions", String.class)).isEqualTo(stored);
        mvc.perform(as(get(ADMIN), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.competitions[0].isTeam").value(isTeam));
    }

    @Test
    void rejectionRequiresReasonAndDoesNotExposeSubmission() throws Exception {
        mvc.perform(json(post(SUBMISSIONS), member, submission(FORM))).andExpect(status().isCreated());
        Long id = competitions.findAll().getFirst().getId();
        mvc.perform(json(patch(ADMIN + "/" + id + "/review"), admin, """
                {"decision":"REJECT"}
                """)).andExpect(status().isBadRequest());
        mvc.perform(json(patch(ADMIN + "/" + id + "/review"), admin, """
                {"decision":"REJECT","reason":"공식 공고를 확인할 수 없음"}
                """)).andExpect(status().isOk())
                .andExpect(jsonPath("$.publicationStatus").value("REJECTED"))
                .andExpect(jsonPath("$.verificationStatus").value("REJECTED"));
        mvc.perform(as(get(COMPETITIONS + "/" + id), member)).andExpect(status().isNotFound());
        assertThat(logs.findAll()).singleElement()
                .satisfies(log -> assertThat(log.getReason()).isEqualTo("공식 공고를 확인할 수 없음"));
    }

    @Test
    void urlLimitCountsTheAutomaticallyAddedSourceLink() throws Exception {
        // 원본이 아닌 링크 10개를 입력하면 원본 링크가 더해져 11개가 되므로, 원본 포함 기준이라고 안내하며 거부한다.
        mvc.perform(json(post(SUBMISSIONS), member, submission(formWithRecruitmentLinks(10))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.requiredInputs[?(@.field == 'urls')].message",
                        hasItem("공모전 URL은 원본 링크를 포함해 최대 10개까지 등록할 수 있습니다.")));
        assertThat(competitions.count()).isZero();

        // 9개를 입력하면 원본 링크를 더해 10개로 등록된다.
        mvc.perform(json(post(SUBMISSIONS), member, submission(formWithRecruitmentLinks(9))))
                .andExpect(status().isCreated());
        assertThat(urls.count()).isEqualTo(10);
    }

    @Test
    void serviceCountsUrlsAfterTheSourceLinkIsAddedAndReportsOnlyTheSourceAwareMessage() {
        // 원본 링크를 직접 넣은 11개, 자동으로 더해져 11개가 되는 10개 모두 거부한다.
        // DTO @Size 메시지와 겹치지 않고 원본 포함 기준 메시지 하나만 남아야 한다.
        for (var links : List.of(links(10, true), links(10, false))) {
            CompetitionSubmissionResponse response = submissions.submit(member.getId(), submissionWith(links));
            assertThat(response.status()).isEqualTo(CompetitionSubmissionResponse.Status.INVALID_INPUT);
            assertThat(response.requiredInputs()).filteredOn(issue -> issue.field().equals("urls")).singleElement()
                    .satisfies(issue -> {
                        assertThat(issue.reason()).isEqualTo("INVALID_VALUE");
                        assertThat(issue.message()).isEqualTo("공모전 URL은 원본 링크를 포함해 최대 10개까지 등록할 수 있습니다.");
                    });
        }
        assertThat(competitions.count()).isZero();

        // 원본 링크 + 9개 = 10개는 허용한다.
        CompetitionSubmissionResponse allowed = submissions.submit(member.getId(), submissionWith(links(9, true)));
        assertThat(allowed.status()).isEqualTo(CompetitionSubmissionResponse.Status.SUBMITTED);
        assertThat(urls.count()).isEqualTo(10);
    }

    @Test
    void submissionRequiresUniversityVerification() throws Exception {
        mvc.perform(json(post(SUBMISSIONS), unverified, submission(FORM))).andExpect(status().isForbidden());
        verifyNoInteractions(extractor);
    }

    @Test
    void concurrentSubmissionsOfSameSourceCreateOneDraft() throws Exception {
        CompetitionSubmissionForm form = new CompetitionSubmissionForm("학생 공모전", Competition.Category.WEB_MOBILE_IT,
                null, null, "공고 설명", null, Instant.parse("2099-01-01T00:00:00Z"),
                List.of(), Competition.ActivityType.COMPETITION, null, null, null, null);
        var barrier = new CountDownLatch(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                barrier.countDown();
                assertThat(barrier.await(5, TimeUnit.SECONDS)).isTrue();
                return submissions.submit(member.getId(), new CompetitionSubmissionRequest(SOURCE, form));
            });
            var second = executor.submit(() -> {
                barrier.countDown();
                assertThat(barrier.await(5, TimeUnit.SECONDS)).isTrue();
                return submissions.submit(admin.getId(), new CompetitionSubmissionRequest(
                        "https://EXAMPLE.COM/contest/", form));
            });
            assertThat(List.of(first.get(10, TimeUnit.SECONDS).status(), second.get(10, TimeUnit.SECONDS).status()))
                    .containsExactlyInAnyOrder(CompetitionSubmissionResponse.Status.SUBMITTED,
                            CompetitionSubmissionResponse.Status.EXISTS);
        }
        assertThat(competitions.count()).isEqualTo(1);
        assertThat(urls.count()).isEqualTo(1);
        verifyNoInteractions(extractor);
    }

    private String officialOwnerForm(String publicationStatus) {
        return """
                {"title":"기존 공고","category":"WEB_MOBILE_IT","summary":"소개","publicationStatus":"%s",
                 "applicationEndAt":"2099-01-01T00:00:00Z",
                 "urls":[{"type":"OFFICIAL","url":"https://official.example.com/contest","primary":true}]}
                """.formatted(publicationStatus);
    }

    private String draftWithOfficialLink() {
        return """
                {"title":"학생 공모전","category":"WEB_MOBILE_IT","summary":"공고 설명","activityType":"COMPETITION",
                 "applicationEndAt":"2099-01-01T00:00:00Z",
                 "urls":[{"type":"OFFICIAL","url":"https://official.example.com/contest/","primary":false}]}
                """;
    }

    private List<CompetitionUrlRequest> links(int recruitmentCount, boolean includeSource) {
        List<CompetitionUrlRequest> links = new java.util.ArrayList<>();
        if (includeSource) {
            links.add(new CompetitionUrlRequest(CompetitionUrl.Type.SOURCE_ORIGINAL, SOURCE, true));
        }
        for (int i = 1; i <= recruitmentCount; i++) {
            links.add(new CompetitionUrlRequest(CompetitionUrl.Type.RECRUITMENT, "https://recruit.example.com/" + i, false));
        }
        return links;
    }

    private CompetitionSubmissionRequest submissionWith(List<CompetitionUrlRequest> links) {
        return new CompetitionSubmissionRequest(SOURCE, new CompetitionSubmissionForm("학생 공모전",
                Competition.Category.WEB_MOBILE_IT, null, null, "공고 설명", null, Instant.parse("2099-01-01T00:00:00Z"),
                links, Competition.ActivityType.COMPETITION, null, null, null, null));
    }

    private String formWithRecruitmentLinks(int count) {
        String links = java.util.stream.IntStream.rangeClosed(1, count)
                .mapToObj(i -> "{\"type\":\"RECRUITMENT\",\"url\":\"https://recruit.example.com/" + i + "\"}")
                .collect(java.util.stream.Collectors.joining(","));
        return FORM.strip().replaceFirst("\\{", "{\"urls\":[" + links + "],");
    }

    private String submission(String form) {
        return "{\"sourceUrl\":\"" + SOURCE + "\",\"draft\":" + form + "}";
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
