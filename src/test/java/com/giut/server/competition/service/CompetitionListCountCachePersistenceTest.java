package com.giut.server.competition.service;

import com.giut.server.competition.dto.request.CompetitionParticipationFilter;
import com.giut.server.competition.dto.request.CompetitionSearchRequest;
import com.giut.server.competition.dto.response.PublicCompetitionListResponse;
import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.repository.CompetitionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 공개 목록 개수 캐시를 실제 JPA·H2로 확인한다. 다른 테스트는 캐시를 끄지만(test config) 이 클래스는 TTL을 켠다.
 * 캐시는 컨텍스트에 하나라 테스트 메서드끼리 키(필터 조합)가 겹치지 않게 한다.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_competition_list_count_cache;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "logging.level.org.hibernate.SQL=OFF", "logging.level.org.hibernate.orm.jdbc.bind=OFF",
        "giut.competition.list-count-cache.ttl=10m"
})
class CompetitionListCountCachePersistenceTest {

    @Autowired private CompetitionService competitionService;
    @Autowired private CompetitionRepository competitions;

    @AfterEach
    void cleanUp() {
        competitions.deleteAll();
    }

    @Test
    void cachesTotalPerFilterAndKeywordButKeepsPageContentAndHasNextFresh() {
        publish(3, Competition.Category.WEB_MOBILE_IT);

        // 첫 요청은 세어서 캐시한다. 검색어 조건도 같다.
        assertPage(list(0, null, null), 3, 2, true, 2);
        assertPage(list(0, "giut", null), 3, 2, true, 2);

        publish(2, Competition.Category.WEB_MOBILE_IT);

        // 같은 필터는 TTL 동안 캐시된 개수(3)를 쓴다. 목록 내용과 다음 페이지 여부는 매번 새로 읽는다.
        PublicCompetitionListResponse cached = list(0, null, null);
        assertPage(cached, 3, 2, true, 2);
        assertThat(cached.competitions()).extracting(c -> c.title()).containsOnly("캐시 대상 4", "캐시 대상 5");

        // 캐시된 개수가 지금 읽은 결과보다 작으면, 읽은 결과가 보여주는 최소 개수(2 + 2 + 다음 페이지 1)로 올린다.
        assertPage(list(1, null, null), 5, 3, true, 2);

        // 마지막 페이지는 읽은 결과만으로 정확한 개수를 안다.
        assertPage(list(2, null, null), 5, 3, false, 1);

        // 검색어는 대소문자·앞뒤 공백과 상관없이 같은 개수를 쓴다(검색 조건이 대소문자를 가리지 않는다).
        assertPage(list(0, " GIUT ", null), 3, 2, true, 2);

        // 검색어나 필터 조합이 다르면 따로 센다.
        assertPage(list(0, "대상", null), 5, 3, true, 2);
        assertPage(list(0, null, Competition.Category.WEB_MOBILE_IT), 5, 3, true, 2);
    }

    @Test
    void keepsTotalsOfDifferentApplicationPeriodsSeparately() {
        // i번째 공모전은 2099-03-0i에 시작해 2099-03-1i에 마감한다(한국 시간 정오).
        for (int i = 1; i <= 6; i++) {
            competitions.saveAndFlush(Competition.create("기간 " + i, Competition.Category.ETC, "Giut 주최", "대학생",
                    "목록 소개", Instant.parse("2099-03-0" + i + "T03:00:00Z"), Instant.parse("2099-03-1" + i + "T03:00:00Z"),
                    Competition.PublicationStatus.PUBLISHED, Competition.VerificationStatus.UNVERIFIED, null));
        }

        assertThat(periodTotal(null, null)).isEqualTo(6);
        assertThat(periodTotal("2099-03-02", null)).isEqualTo(5);
        assertThat(periodTotal("2099-03-03", null)).isEqualTo(4);
        assertThat(periodTotal(null, "2099-03-13")).isEqualTo(3);
        assertThat(periodTotal(null, "2099-03-14")).isEqualTo(4);
        assertThat(periodTotal("2099-03-02", "2099-03-14")).isEqualTo(3);
    }

    @Test
    void keepsTotalsOfDifferentParticipationFiltersSeparately() {
        publishWithParticipation(2, Competition.ParticipationType.TEAM);
        publishWithParticipation(3, Competition.ParticipationType.INDIVIDUAL);
        publishWithParticipation(1, Competition.ParticipationType.BOTH);
        publishWithParticipation(1, null);

        assertThat(participationTotal(null)).isEqualTo(7);
        assertThat(participationTotal(CompetitionParticipationFilter.TEAM)).isEqualTo(3);
        assertThat(participationTotal(CompetitionParticipationFilter.INDIVIDUAL)).isEqualTo(4);

        // 공모전이 늘어도 필터마다 처음 센 개수를 그대로 쓴다. 즉 위 개수는 캐시에서 나온다.
        publishWithParticipation(1, Competition.ParticipationType.BOTH);
        assertThat(participationTotal(null)).isEqualTo(7);
        assertThat(participationTotal(CompetitionParticipationFilter.TEAM)).isEqualTo(3);
        assertThat(participationTotal(CompetitionParticipationFilter.INDIVIDUAL)).isEqualTo(4);
    }

    private void publishWithParticipation(int count, Competition.ParticipationType type) {
        Instant now = Instant.now();
        for (int i = 0; i < count; i++) {
            Competition competition = Competition.create("참가 형태", Competition.Category.GAME_SOFTWARE, "Giut 주최",
                    "대학생", "목록 소개", now.minusSeconds(3600), now.plusSeconds(86_400),
                    Competition.PublicationStatus.PUBLISHED, Competition.VerificationStatus.UNVERIFIED, null);
            competition.changeParticipationType(type);
            competitions.saveAndFlush(competition);
        }
    }

    /** 결과가 모두 한 페이지(2건)를 넘어 전체 개수를 캐시에서 가져온다. */
    private long participationTotal(CompetitionParticipationFilter participation) {
        return competitionService.getCompetitions(1L, new CompetitionSearchRequest(0, 2, null,
                Competition.Category.GAME_SOFTWARE, null, null, null, null, null, participation)).totalElements();
    }

    /** 결과가 모두 한 페이지(2건)를 넘어 전체 개수를 캐시에서 가져온다. */
    private long periodTotal(String from, String to) {
        return competitionService.getCompetitions(1L, new CompetitionSearchRequest(0, 2, null, Competition.Category.ETC,
                null, null, null, from == null ? null : LocalDate.parse(from), to == null ? null : LocalDate.parse(to), null))
                .totalElements();
    }

    private PublicCompetitionListResponse list(int page, String keyword, Competition.Category category) {
        return competitionService.getCompetitions(
                1L, new CompetitionSearchRequest(page, 2, keyword, category, null));
    }

    private static void assertPage(PublicCompetitionListResponse response, long totalElements, int totalPages,
                                   boolean hasNext, int contentSize) {
        assertThat(response.totalElements()).isEqualTo(totalElements);
        assertThat(response.totalPages()).isEqualTo(totalPages);
        assertThat(response.hasNext()).isEqualTo(hasNext);
        assertThat(response.competitions()).hasSize(contentSize);
    }

    private void publish(int count, Competition.Category category) {
        Instant now = Instant.now();
        long existing = competitions.count();
        for (int i = 1; i <= count; i++) {
            competitions.saveAndFlush(Competition.create("캐시 대상 " + (existing + i), category, "Giut 주최", "대학생",
                    "목록 소개", now.minusSeconds(3600), now.plusSeconds(86_400),
                    Competition.PublicationStatus.PUBLISHED, Competition.VerificationStatus.UNVERIFIED, null));
        }
    }
}
