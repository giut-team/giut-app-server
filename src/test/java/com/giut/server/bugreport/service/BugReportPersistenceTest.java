package com.giut.server.bugreport.service;

import com.giut.server.auth.security.JwtProvider;
import com.giut.server.bugreport.entity.BugReport;
import com.giut.server.bugreport.repository.BugReportRepository;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 보안 필터와 따로 만든 H2 DB로 목록과 완료 처리 API를 확인한다. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_bug_report;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false", "spring.jpa.show-sql=false",
        "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=", "DISCORD_PROFILE_REPORT_WEBHOOK_URL=",
        "app.ai-extraction.jobs.worker-enabled=false", "app.push.worker-enabled=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class BugReportPersistenceTest {

    private static final String MY_LIST = "/api/bug-reports/me";
    private static final String ADMIN_LIST = "/api/admin/bug-reports";
    private static final Instant FIRST = Instant.parse("2026-12-31T00:00:00Z");

    @Autowired private WebApplicationContext context;
    @Autowired private JwtProvider jwt;
    @Autowired private UserRepository users;
    @Autowired private BugReportRepository reports;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManagerFactory entityManagerFactory;
    private MockMvc mvc;
    private User admin;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        admin = users.saveAndFlush(User.createAdmin("bug-admin@example.com", "hash", "관리자"));
    }

    @AfterEach
    void cleanUp() {
        reports.deleteAll();
        users.deleteAll();
    }

    @Test
    void adminSeesEveryReportLatestFirstAndFiltersByStatusButStudentCannot() throws Exception {
        User minjae = member("민재");
        long resolved = report(minjae, "첫 번째", FIRST);
        long sameTimeEarlierId = report(member("서연"), "두 번째", FIRST.plusSeconds(1));
        long sameTimeLaterId = report(minjae, "세 번째", FIRST.plusSeconds(1));
        jdbc.update("update bug_reports set status = 'RESOLVED', reply = '고쳤습니다', replied_by_user_id = ? where id = ?",
                admin.getId(), resolved);

        mvc.perform(as(admin, get(ADMIN_LIST))).andExpect(status().isOk())
                .andExpect(jsonPath("$.reports[*].id").value(
                        contains((int) sameTimeLaterId, (int) sameTimeEarlierId, (int) resolved)))
                .andExpect(jsonPath("$.reports[1].reporterNickname").value("서연"))
                .andExpect(jsonPath("$.reports[1].reply").value(nullValue()))
                .andExpect(jsonPath("$.reports[2].reporterUserId").value(minjae.getId()))
                .andExpect(jsonPath("$.reports[2].reply").value("고쳤습니다"))
                .andExpect(jsonPath("$.reports[2].repliedByUserId").value(admin.getId()))
                .andExpect(jsonPath("$.totalElements").value(3));
        mvc.perform(as(admin, get(ADMIN_LIST).param("status", "RESOLVED"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.reports[*].id").value(contains((int) resolved)));
        mvc.perform(as(minjae, get(ADMIN_LIST))).andExpect(status().isForbidden());
    }

    @Test
    void adminListQueriesDoNotGrowWithTheNumberOfReports() throws Exception {
        for (int i = 0; i < 10; i++) {
            long id = report(member("회원" + i), "내용", FIRST.plusSeconds(i));
            jdbc.update("update bug_reports set replied_by_user_id = ? where id = ?", admin.getId(), id);
        }
        var stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        try {
            for (String query : new String[]{"", "&status=RECEIVED"}) {
                stats.clear();
                mvc.perform(as(admin, get(ADMIN_LIST + "?size=1" + query))).andExpect(status().isOk());
                long one = stats.getPrepareStatementCount();
                stats.clear();
                mvc.perform(as(admin, get(ADMIN_LIST + "?size=10" + query))).andExpect(status().isOk())
                        .andExpect(jsonPath("$.reports.length()").value(10));
                assertThat(stats.getPrepareStatementCount()).as("조건 '%s'", query).isEqualTo(one);
            }
        } finally {
            stats.setStatisticsEnabled(false);
        }
    }

    /** 학교 인증 필터는 servletPath로 주소를 비교하므로 요청에 함께 넣는다. */
    @Test
    void unverifiedMemberSeesOnlyOwnReportsLatestFirstWithReplyButNotWhoReplied() throws Exception {
        User minjae = member("민재");
        long latest = report(minjae, "나중에 보낸 것", FIRST.plusSeconds(60));
        long replied = report(minjae, "먼저 보낸 것", FIRST);
        report(member("서연"), "다른 회원의 것", FIRST.plusSeconds(30));
        jdbc.update("""
                update bug_reports set status = 'RESOLVED', resolved_at = ?, reply = '고쳤습니다', replied_at = ?,
                replied_by_user_id = ? where id = ?
                """, utc(FIRST.plusSeconds(200)), utc(FIRST.plusSeconds(100)), admin.getId(), replied);

        String body = mvc.perform(as(minjae, get(MY_LIST).servletPath(MY_LIST))).andExpect(status().isOk())
                .andExpect(jsonPath("$.reports[*].id").value(contains((int) latest, (int) replied)))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.reports[0].status").value("RECEIVED"))
                .andExpect(jsonPath("$.reports[0].reply").value(nullValue()))
                .andExpect(jsonPath("$.reports[1].status").value("RESOLVED"))
                .andExpect(jsonPath("$.reports[1].resolvedAt").value("2026-12-31T00:03:20Z"))
                .andExpect(jsonPath("$.reports[1].reply").value("고쳤습니다"))
                .andExpect(jsonPath("$.reports[1].repliedAt").value("2026-12-31T00:01:40Z"))
                .andExpect(jsonPath("$.reports[1].repliedByUserId").doesNotExist())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).doesNotContain("repliedBy", admin.getNickname());

        mvc.perform(as(minjae, get("/api/bug-reports").servletPath("/api/bug-reports")))
                .andExpect(status().isForbidden());
        mvc.perform(get(MY_LIST).servletPath(MY_LIST)).andExpect(status().isUnauthorized());
    }

    @Test
    void bothListsRejectInvalidPageAndAdminListRejectsUnknownStatus() throws Exception {
        User minjae = member("민재");
        for (String query : new String[]{"size=0", "size=101", "page=-1", "page=2147483647&size=100"}) {
            mvc.perform(as(minjae, get(MY_LIST + "?" + query).servletPath(MY_LIST))).andExpect(status().isBadRequest());
            mvc.perform(as(admin, get(ADMIN_LIST + "?" + query))).andExpect(status().isBadRequest());
        }
        mvc.perform(as(admin, get(ADMIN_LIST + "?status=UNKNOWN"))).andExpect(status().isBadRequest());
    }

    @Test
    void adminResolvesReceivedReportOnlyOnce() throws Exception {
        User minjae = member("민재");
        long id = report(minjae, "앱이 꺼져요", FIRST);

        mvc.perform(resolve(minjae, id, "RESOLVED")).andExpect(status().isForbidden());
        mvc.perform(resolve(admin, id, "RECEIVED")).andExpect(status().isBadRequest());
        assertThat(reports.findById(id).orElseThrow().getStatus()).isEqualTo(BugReport.Status.RECEIVED);

        mvc.perform(resolve(admin, id, "RESOLVED")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.reporterNickname").value("민재"));
        BugReport resolved = reports.findById(id).orElseThrow();
        assertThat(resolved.getStatus()).isEqualTo(BugReport.Status.RESOLVED);
        assertThat(resolved.getResolvedAt()).isNotNull();

        mvc.perform(resolve(admin, id, "RESOLVED")).andExpect(status().isConflict());
        assertThat(reports.findById(id).orElseThrow().getResolvedAt()).isEqualTo(resolved.getResolvedAt());
        mvc.perform(resolve(admin, id + 1, "RESOLVED")).andExpect(status().isNotFound());
    }

    private User member(String nickname) {
        return users.saveAndFlush(User.createOAuthUser(
                nickname + "@example.invalid", nickname, User.OAuthProvider.KAKAO, "kakao-" + nickname));
    }

    private long report(User reporter, String content, Instant createdAt) {
        return reports.saveAndFlush(BugReport.create(reporter, content, null, null, null, createdAt)).getId();
    }

    private MockHttpServletRequestBuilder resolve(User user, long id, String status) {
        return as(user, patch(ADMIN_LIST + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"" + status + "\"}"));
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private MockHttpServletRequestBuilder as(User user, MockHttpServletRequestBuilder request) {
        return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt.generateAccessToken(user));
    }
}
