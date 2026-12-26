package com.giut.server.competition.service;

import com.giut.server.auth.security.JwtProvider;
import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.repository.CompetitionRepository;
import com.giut.server.competition.repository.CompetitionScrapRepository;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 공모전 목록의 scrapped가 요청한 사용자 기준인지 실제 보안·MVC·JPA로 확인한다. 이 클래스 전용 H2만 쓴다. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_competition_list_scrapped;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "logging.level.org.hibernate.SQL=OFF", "logging.level.org.hibernate.orm.jdbc.bind=OFF",
        // 워커가 주기적으로 보내는 SQL이 쿼리 수 측정에 섞이지 않게 끈다.
        "app.ai-extraction.jobs.worker-enabled=false", "app.push.worker-enabled=false"
})
class CompetitionListScrappedPersistenceTest {
    @Autowired private WebApplicationContext context;
    @Autowired private JwtProvider jwt;
    @Autowired private UserRepository users;
    @Autowired private CompetitionRepository competitions;
    @Autowired private CompetitionScrapRepository scraps;
    @Autowired private CompetitionTop5Cache top5Cache;
    @Autowired private EntityManagerFactory entityManagerFactory;
    private MockMvc mvc;
    private User me;
    private User other;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        me = verifiedUser("scrapped-me");
        other = verifiedUser("scrapped-other");
    }

    @AfterEach
    void cleanUp() {
        scraps.deleteAll();
        competitions.deleteAll();
        users.deleteAll();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/competitions", "/api/competitions/closing-soon", "/api/competitions/top5"})
    void scrappedReflectsOnlyTheCallersOwnScraps(String endpoint) throws Exception {
        Competition mine = competition();
        Competition others = competition();
        Competition both = competition();
        Competition nobody = competition();
        top5Cache.refresh(); // 이후 스크랩 변경은 Top5 캐시를 갱신하지 않아도 보여야 한다.
        scrap(me, mine);
        scrap(other, others);
        scrap(me, both);
        scrap(other, both);

        expectScrapped(endpoint, me, mine, both);
        expectScrapped(endpoint, other, others, both);

        mvc.perform(as(me, delete("/api/competitions/" + both.getId() + "/scrap"))).andExpect(status().isOk());
        scrap(me, nobody);

        expectScrapped(endpoint, me, mine, nobody);
        expectScrapped(endpoint, other, others, both);
    }

    @Test
    void top5UsesCurrentScrapCountsWithoutChangingCachedRankAndMatchesDetail() throws Exception {
        Competition first = competition();
        Competition second = competition();
        top5Cache.refresh();
        var initialOrder = top5Cache.getPublishedTop5(me.getId()).stream()
                .map(response -> response.id()).toList();
        assertThat(initialOrder).hasSize(2);
        expectTop5AndDetail(first, 0, false);

        scrap(me, first);
        scrap(other, first);
        expectTop5AndDetail(first, 2, true);
        assertThat(top5Cache.getPublishedTop5(me.getId()).stream().map(response -> response.id()).toList())
                .isEqualTo(initialOrder);

        mvc.perform(as(me, delete("/api/competitions/" + first.getId() + "/scrap"))).andExpect(status().isOk());
        expectTop5AndDetail(first, 1, false);
        mvc.perform(as(other, delete("/api/competitions/" + first.getId() + "/scrap"))).andExpect(status().isOk());
        expectTop5AndDetail(first, 0, false);
        expectTop5AndDetail(second, 0, false);
        assertThat(top5Cache.getPublishedTop5(me.getId()).stream().map(response -> response.id()).toList())
                .isEqualTo(initialOrder);
    }

    private void expectTop5AndDetail(Competition competition, int count, boolean mine) throws Exception {
        mvc.perform(as(me, get("/api/competitions/top5"))).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == " + competition.getId() + ")].scrapCount", contains(count)))
                .andExpect(jsonPath("$[?(@.id == " + competition.getId() + ")].scrapped", contains(mine)));
        mvc.perform(as(me, get("/api/competitions/" + competition.getId()))).andExpect(status().isOk())
                .andExpect(jsonPath("$.scrapCount").value(count))
                .andExpect(jsonPath("$.scrapped").value(mine));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/competitions", "/api/competitions/closing-soon"})
    void scrapLookupRunsOnceRegardlessOfCompetitionCount(String endpoint) throws Exception {
        for (int i = 0; i < 6; i++) {
            scrap(me, competition());
        }
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        try {
            list(endpoint, 1); // 전체 개수 캐시를 먼저 채워 두 측정의 조건을 맞춘다.
            stats.clear();
            list(endpoint, 1);
            long statementsForOne = stats.getPrepareStatementCount();

            stats.clear();
            list(endpoint, 5);
            assertThat(stats.getPrepareStatementCount()).isEqualTo(statementsForOne);
            assertThat(scrapLookups(stats)).isEqualTo(1);
        } finally {
            stats.setStatisticsEnabled(false);
        }
    }

    @Test
    void top5ScrapLookupRunsOnceRegardlessOfCompetitionCount() throws Exception {
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        try {
            scrap(me, competition());
            long statementsForOne = top5Statements(stats, 1);
            for (int i = 0; i < 5; i++) {
                scrap(me, competition());
            }
            assertThat(top5Statements(stats, 5)).isEqualTo(statementsForOne);
        } finally {
            stats.setStatisticsEnabled(false);
        }
    }

    private long top5Statements(Statistics stats, int expectedSize) throws Exception {
        top5Cache.refresh();
        stats.clear();
        mvc.perform(as(me, get("/api/competitions/top5"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(expectedSize));
        assertThat(scrapLookups(stats)).isEqualTo(1);
        return stats.getPrepareStatementCount();
    }

    private long scrapLookups(Statistics stats) {
        return Arrays.stream(stats.getQueries())
                .filter(query -> query.contains("CompetitionScrap") && query.contains(":userId"))
                .mapToLong(query -> stats.getQueryStatistics(query).getExecutionCount())
                .sum();
    }

    private void list(String endpoint, int size) throws Exception {
        mvc.perform(as(me, get(endpoint).param("size", String.valueOf(size))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.competitions.length()").value(size));
    }

    /** 공모전 4개를 id 오름차순으로 만들었으므로, 응답 순서와 무관하게 id별 값을 모두 비교한다. */
    private void expectScrapped(String endpoint, User caller, Competition... scrapped) throws Exception {
        String list = endpoint.endsWith("/top5") ? "$" : "$.competitions";
        var result = mvc.perform(as(caller, get(endpoint))).andExpect(status().isOk())
                .andExpect(jsonPath(list + ".length()").value(4));
        for (Competition competition : competitions.findAll()) {
            boolean expected = Arrays.stream(scrapped).anyMatch(s -> s.getId().equals(competition.getId()));
            result.andExpect(jsonPath(list + "[?(@.id == " + competition.getId() + ")].scrapped",
                    contains(expected)));
        }
    }

    private void scrap(User user, Competition competition) throws Exception {
        mvc.perform(as(user, post("/api/competitions/" + competition.getId() + "/scrap"))).andExpect(status().isOk());
    }

    private User verifiedUser(String name) {
        User user = User.createOAuthUser(name + "@example.com", "회원", User.OAuthProvider.KAKAO, name);
        user.verifyUniversityEmail(name + "@uos.ac.kr");
        return users.saveAndFlush(user);
    }

    private Competition competition() {
        Instant now = Instant.now();
        return competitions.saveAndFlush(Competition.create("스크랩 표시", Competition.Category.WEB_MOBILE_IT,
                "주최", "대학생", "목록 소개", now.minusSeconds(3600), now.plusSeconds(7200),
                Competition.PublicationStatus.PUBLISHED, Competition.VerificationStatus.MANUALLY_VERIFIED, null));
    }

    private MockHttpServletRequestBuilder as(User actor, MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + jwt.generateAccessToken(actor)).with(servletRequest -> {
            servletRequest.setServletPath(servletRequest.getRequestURI());
            return servletRequest;
        });
    }
}
