package com.giut.server.team.service;

import com.giut.server.auth.security.JwtProvider;
import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.repository.CompetitionRepository;
import com.giut.server.team.entity.Team;
import com.giut.server.team.entity.TeamApplication;
import com.giut.server.team.entity.TeamApplicationQuestion;
import com.giut.server.team.entity.TeamMember;
import com.giut.server.team.entity.TeamRecruitment;
import com.giut.server.team.repository.TeamApplicationQuestionRepository;
import com.giut.server.team.repository.TeamApplicationRepository;
import com.giut.server.team.repository.TeamMemberRepository;
import com.giut.server.team.repository.TeamRecruitmentRepository;
import com.giut.server.team.repository.TeamRepository;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:team_application_availability;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false",
        "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "DISCORD_ALERT_WEBHOOK_URL=",
        "DISCORD_SLOW_API_WEBHOOK_URL=",
        "app.ai-extraction.jobs.worker-enabled=false",
        "app.push.worker-enabled=false"
})
class TeamApplicationAvailabilityPersistenceTest {

    private static final String MY_APPLICATIONS = "/api/teams/applications/me";
    private static final String ROLE_CODE = "BACKEND_DEVELOPER";

    @Autowired WebApplicationContext context;
    @Autowired JwtProvider jwt;
    @Autowired UserRepository users;
    @Autowired CompetitionRepository competitions;
    @Autowired TeamRepository teams;
    @Autowired TeamMemberRepository members;
    @Autowired TeamRecruitmentRepository recruitments;
    @Autowired TeamApplicationQuestionRepository questions;
    @Autowired TeamApplicationRepository applications;

    private MockMvc mvc;
    private User leader;
    private User applicant;
    private Team team;
    private TeamApplicationQuestion question;
    private String teamApplications;

    /**
     * 기본은 H2. GIUT_TEAM_APPLICATION_MYSQL_TEST=true이면 TLS가 활성화된
     * 127.0.0.1:33470/giut_team_application_test의 일회용 스키마에서 같은 테스트를 실행한다.
     * create-drop을 위해 이 스키마에만 권한이 있는 giut_team_application_test 계정과
     * GIUT_TEAM_APPLICATION_MYSQL_PASSWORD를 준비해야 한다.
     */
    @DynamicPropertySource
    static void useDisposableMySql(DynamicPropertyRegistry properties) {
        if (!"true".equals(System.getenv("GIUT_TEAM_APPLICATION_MYSQL_TEST"))) {
            return;
        }
        String password = System.getenv("GIUT_TEAM_APPLICATION_MYSQL_PASSWORD");
        if (password == null || password.isBlank()) {
            throw new IllegalStateException("GIUT_TEAM_APPLICATION_MYSQL_PASSWORD is required for the MySQL test.");
        }
        properties.add("spring.datasource.url", () ->
                "jdbc:mysql://127.0.0.1:33470/giut_team_application_test?sslMode=REQUIRED");
        properties.add("spring.datasource.username", () -> "giut_team_application_test");
        properties.add("spring.datasource.password", () -> password);
        properties.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        properties.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.MySQLDialect");
    }

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        leader = createUser("팀장");
        applicant = createUser("지원자");
        Instant now = Instant.now();
        Competition competition = competitions.save(Competition.create(
                "지원서 테스트 공모전", Competition.Category.WEB_MOBILE_IT, "주최사", "대학생", "공모전 소개",
                now.minusSeconds(3600), now.plusSeconds(3600),
                Competition.PublicationStatus.PUBLISHED, Competition.VerificationStatus.MANUALLY_VERIFIED, leader
        ));
        team = teams.save(Team.create(competition, leader, "지원할 팀", null,
                Team.ActivityMode.HYBRID, (short) 4, (short) 1, Team.MeetingPlace.CAMPUS));
        members.save(TeamMember.createLeader(team.getId(), leader.getId()));
        recruitments.save(TeamRecruitment.create(team.getId(), ROLE_CODE, (short) 1));
        question = questions.save(TeamApplicationQuestion.create(team.getId(), "지원 동기는 무엇인가요?", true, 1));
        teamApplications = "/api/teams/" + team.getId() + "/applications";
    }

    @Test
    void savesAndReturnsOnlySelectedWeekdaysWithTheirTimeSlots() throws Exception {
        submit("""
                ,"weeklyAvailableHours":5,"meetingAvailability":[
                    {"dayOfWeek":"TUESDAY","timeSlots":["EVENING"]},
                    {"dayOfWeek":"WEDNESDAY","timeSlots":["AFTERNOON"]}
                ]
                """).andExpect(status().isCreated());

        mvc.perform(as(applicant, get(MY_APPLICATIONS))).andExpect(status().isOk())
                .andExpect(jsonPath("$.applications[0].meetingAvailability.length()").value(2))
                .andExpect(jsonPath("$.applications[0].meetingAvailability[0].dayOfWeek").value("TUESDAY"))
                .andExpect(jsonPath("$.applications[0].meetingAvailability[0].timeSlots[0]").value("EVENING"))
                .andExpect(jsonPath("$.applications[0].meetingAvailability[1].dayOfWeek").value("WEDNESDAY"))
                .andExpect(jsonPath("$.applications[0].meetingAvailability[1].timeSlots[0]").value("AFTERNOON"))
                .andExpect(jsonPath("$.applications[0].meetingTimeSlots[0]").value("AFTERNOON"))
                .andExpect(jsonPath("$.applications[0].meetingTimeSlots[1]").value("EVENING"));
    }

    @Test
    void sortsAvailabilityAndUsesItInsteadOfLegacyTimeSlots() throws Exception {
        submit("""
                ,"weeklyAvailableHours":5,"meetingTimeSlots":["AFTERNOON"],"meetingAvailability":[
                    {"dayOfWeek":"FRIDAY","timeSlots":["EVENING","MORNING"]},
                    {"dayOfWeek":"MONDAY","timeSlots":["MORNING"]}
                ]
                """).andExpect(status().isCreated());

        mvc.perform(as(applicant, get(MY_APPLICATIONS))).andExpect(status().isOk())
                .andExpect(jsonPath("$.applications[0].meetingAvailability[0].dayOfWeek").value("MONDAY"))
                .andExpect(jsonPath("$.applications[0].meetingAvailability[1].dayOfWeek").value("FRIDAY"))
                .andExpect(jsonPath("$.applications[0].meetingAvailability[1].timeSlots[0]").value("MORNING"))
                .andExpect(jsonPath("$.applications[0].meetingAvailability[1].timeSlots[1]").value("EVENING"))
                .andExpect(jsonPath("$.applications[0].meetingTimeSlots.length()").value(2))
                .andExpect(jsonPath("$.applications[0].meetingTimeSlots[0]").value("MORNING"))
                .andExpect(jsonPath("$.applications[0].meetingTimeSlots[1]").value("EVENING"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            ,"meetingAvailability":[{"dayOfWeek":"TUESDAY","timeSlots":["EVENING"]}] | 회의 가능 시간대를 선택하면 주간 투자 가능 시간도 입력해야 합니다.
            ,"weeklyAvailableHours":5,"meetingAvailability":[{"dayOfWeek":"TUESDAY","timeSlots":["EVENING","EVENING"]}] | 같은 요일이나 같은 요일의 시간대를 중복 선택할 수 없습니다.
            ,"weeklyAvailableHours":5,"meetingAvailability":[{"dayOfWeek":"TUESDAY","timeSlots":[]}] | 요일마다 회의 가능 시간대를 하나 이상 선택해야 합니다.
            ,"weeklyAvailableHours":5,"meetingAvailability":[{"timeSlots":["EVENING"]}] | 요일은 필수입니다.
            """)
    void rejectsInvalidWeekdayAvailability(String fields, String message) throws Exception {
        submit(fields).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(message));
    }

    @Test
    void rejectsDuplicateWeekdays() throws Exception {
        submit("""
                ,"weeklyAvailableHours":5,"meetingAvailability":[
                    {"dayOfWeek":"TUESDAY","timeSlots":["MORNING"]},
                    {"dayOfWeek":"TUESDAY","timeSlots":["EVENING"]}
                ]
                """).andExpect(status().isBadRequest());
    }

    @Test
    void submittedAvailabilityAndAnswersAreVisibleToApplicantAndTeamLeader() throws Exception {
        submit(",\"weeklyAvailableHours\":20,\"meetingTimeSlots\":[\"EVENING\",\"MORNING\"]")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.weeklyAvailableHours").value(20))
                .andExpect(jsonPath("$.meetingTimeSlots[0]").value("MORNING"))
                .andExpect(jsonPath("$.meetingTimeSlots[1]").value("EVENING"));

        assertThat(applications.findAllByUserIdOrderByAppliedAtDesc(applicant.getId()))
                .singleElement()
                .satisfies(application -> {
                    assertThat(application.getWeeklyAvailableHours()).isEqualTo(20);
                    assertThat(application.getMeetingTimeSlots()).containsExactly(
                            TeamApplication.MeetingTimeSlot.MORNING, TeamApplication.MeetingTimeSlot.EVENING);
                });

        ResultActions myApplications = mvc.perform(as(applicant, get(MY_APPLICATIONS)))
                .andExpect(jsonPath("$.applications[0].team.name").value("지원할 팀"));
        ResultActions pendingApplications = mvc.perform(as(leader, get(teamApplications)))
                .andExpect(jsonPath("$.applications[0].applicantNickname").value("지원자"));
        for (ResultActions response : new ResultActions[]{myApplications, pendingApplications}) {
            response.andExpect(status().isOk())
                    .andExpect(jsonPath("$.applications[0].userId").value(applicant.getId()))
                    .andExpect(jsonPath("$.applications[0].weeklyAvailableHours").value(20))
                    .andExpect(jsonPath("$.applications[0].meetingTimeSlots[0]").value("MORNING"))
                    .andExpect(jsonPath("$.applications[0].meetingTimeSlots[1]").value("EVENING"))
                    .andExpect(jsonPath("$.applications[0].meetingAvailability").isEmpty())
                    .andExpect(jsonPath("$.applications[0].answers[0].answer").value("백엔드 구현에 참여하고 싶습니다."));
        }
        User other = createUser("다른 사용자");
        mvc.perform(as(other, get(teamApplications))).andExpect(status().isForbidden());
        mvc.perform(as(other, get(MY_APPLICATIONS)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applications").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            ",\"weeklyAvailableHours\":1",
            ",\"weeklyAvailableHours\":1,\"meetingTimeSlots\":[]"
    })
    void supportsSubmittingHoursWithoutAnyMeetingTimeSlot(String fields) throws Exception {
        submit(fields).andExpect(status().isCreated())
                .andExpect(jsonPath("$.weeklyAvailableHours").value(1))
                .andExpect(jsonPath("$.meetingTimeSlots").isEmpty());
        mvc.perform(as(applicant, get(MY_APPLICATIONS))).andExpect(status().isOk())
                .andExpect(jsonPath("$.applications[0].weeklyAvailableHours").value(1))
                .andExpect(jsonPath("$.applications[0].meetingTimeSlots").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ",\"meetingTimeSlots\":[]"})
    void requestWithoutSelectedAvailabilityDoesNotRequireHours(String fields) throws Exception {
        submit(fields).andExpect(status().isCreated())
                .andExpect(jsonPath("$.weeklyAvailableHours").isEmpty())
                .andExpect(jsonPath("$.meetingTimeSlots").isEmpty());
        mvc.perform(as(leader, get(teamApplications))).andExpect(status().isOk())
                .andExpect(jsonPath("$.applications[0].weeklyAvailableHours").isEmpty())
                .andExpect(jsonPath("$.applications[0].meetingTimeSlots").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            ",\"weeklyAvailableHours\":0",
            ",\"weeklyAvailableHours\":21",
            ",\"meetingTimeSlots\":[\"MORNING\"]",
            ",\"weeklyAvailableHours\":5,\"meetingTimeSlots\":[\"NIGHT\"]",
            ",\"weeklyAvailableHours\":5,\"meetingTimeSlots\":[null]",
            ",\"weeklyAvailableHours\":5,\"meetingTimeSlots\":[\"MORNING\",\"MORNING\"]"
    })
    void invalidAvailabilityIsRejectedWithoutSavingApplication(String fields) throws Exception {
        submit(fields).andExpect(status().isBadRequest());
        assertThat(applications.findAllByUserIdOrderByAppliedAtDesc(applicant.getId())).isEmpty();
    }

    @Test
    void directInvitationsDoNotRequireAvailability() {
        TeamApplication invitation = applications.saveAndFlush(
                TeamApplication.createInvitation(team.getId(), applicant.getId(), ROLE_CODE, null)
        );
        assertThat(applications.findById(invitation.getId()).orElseThrow().getWeeklyAvailableHours()).isNull();
    }

    @Test
    void applicationFactoryAcceptsNullMeetingTimeSlots() {
        TeamApplication application = TeamApplication.create(team.getId(), applicant.getId(), ROLE_CODE, null, 4, null);
        assertThat(application.getWeeklyAvailableHours()).isEqualTo(4);
        assertThat(application.getMeetingTimeSlots()).isNull();
    }

    private ResultActions submit(String availabilityFields) throws Exception {
        String body = """
                {"roleCode":"%s","answers":[{"questionId":%d,"answer":"백엔드 구현에 참여하고 싶습니다."}]%s}
                """.formatted(ROLE_CODE, question.getId(), availabilityFields);
        return mvc.perform(as(applicant, post(teamApplications)).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private User createUser(String nickname) {
        return users.save(User.createAdmin(UUID.randomUUID() + "@example.com", "encoded", nickname));
    }

    private MockHttpServletRequestBuilder as(User user, MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + jwt.generateAccessToken(user)).with(servletRequest -> {
            servletRequest.setServletPath(servletRequest.getRequestURI());
            return servletRequest;
        });
    }
}
