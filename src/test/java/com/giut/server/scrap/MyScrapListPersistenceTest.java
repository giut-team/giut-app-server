package com.giut.server.scrap;

import com.giut.server.auth.security.JwtProvider;
import com.giut.server.chat.entity.ChatRoom;
import com.giut.server.chat.entity.ChatRoomMember;
import com.giut.server.chat.repository.ChatRoomRepository;
import com.giut.server.chat.repository.ChatRoomMemberRepository;
import com.giut.server.chat.repository.ChatMessageRepository;
import org.springframework.http.MediaType;
import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.entity.CompetitionScrap;
import com.giut.server.competition.repository.CompetitionRepository;
import com.giut.server.competition.repository.CompetitionScrapRepository;
import com.giut.server.team.entity.Team;
import com.giut.server.team.entity.TeamMember;
import com.giut.server.team.entity.TeamScrap;
import com.giut.server.team.repository.TeamMemberRepository;
import com.giut.server.team.repository.TeamRepository;
import com.giut.server.team.repository.TeamScrapRepository;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real security filters, HTTP endpoints and isolated H2 database. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_my_scraps;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false", "spring.jpa.show-sql=false",
        "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_SLOW_API_ENABLED=false",
        "DISCORD_PROFILE_REPORT_ENABLED=false", "app.ai-extraction.jobs.worker-enabled=false",
        "app.push.worker-enabled=false", "logging.level.org.hibernate.SQL=OFF"
})
class MyScrapListPersistenceTest {
    private static final String COMPETITIONS = "/api/competitions/scraps/me";
    private static final String TEAMS = "/api/teams/scraps/me";
    @Autowired WebApplicationContext context;
    @Autowired JwtProvider jwt;
    @Autowired UserRepository users;
    @Autowired CompetitionRepository competitions;
    @Autowired CompetitionScrapRepository competitionScraps;
    @Autowired TeamRepository teams;
    @Autowired TeamScrapRepository teamScraps;
    @Autowired TeamMemberRepository teamMembers;
    @Autowired EntityManagerFactory emf;
    @Autowired ChatRoomRepository chatRooms;
    @Autowired ChatRoomMemberRepository chatMembers;
    @Autowired ChatMessageRepository chatMessages;
    MockMvc mvc;
    User me;
    User other;

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        me = user("scrap-me");
        other = user("scrap-other");
    }

    @AfterEach void tearDown() {
        chatMessages.deleteAll();
        chatMembers.deleteAll();
        chatRooms.deleteAll();
        teamScraps.deleteAll();
        teamMembers.deleteAll();
        teams.deleteAll();
        competitionScraps.deleteAll();
        competitions.deleteAll();
        users.deleteAll();
    }

    @Test void competitionsAreIsolatedOrderedAndPagedIncludingEndedOnlyWhenPublished() throws Exception {
        Competition first = competition("first", Competition.PublicationStatus.PUBLISHED, "2099-01-01T00:00:00Z");
        Competition ended = competition("ended", Competition.PublicationStatus.PUBLISHED, "2020-01-01T00:00:00Z");
        Competition hidden = competition("hidden", Competition.PublicationStatus.ARCHIVED, "2099-01-01T00:00:00Z");
        Competition others = competition("others", Competition.PublicationStatus.PUBLISHED, "2099-01-01T00:00:00Z");
        competitionScraps.saveAndFlush(CompetitionScrap.create(me, first));
        competitionScraps.saveAndFlush(CompetitionScrap.create(me, ended));
        competitionScraps.saveAndFlush(CompetitionScrap.create(me, hidden));
        competitionScraps.saveAndFlush(CompetitionScrap.create(other, others));

        mvc.perform(as(me, get(COMPETITIONS).param("size", "1"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.competitions[0].id").value(ended.getId()))
                .andExpect(jsonPath("$.competitions[0].scrapped").value(true))
                .andExpect(jsonPath("$.totalElements").value(2)).andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.hasNext").value(true));
        mvc.perform(as(me, get(COMPETITIONS).param("size", "1").param("page", "1"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.competitions[0].id").value(first.getId()))
                .andExpect(jsonPath("$.hasNext").value(false));
        mvc.perform(as(other, get(COMPETITIONS))).andExpect(status().isOk())
                .andExpect(jsonPath("$.competitions.length()").value(1))
                .andExpect(jsonPath("$.competitions[0].id").value(others.getId()));
        mvc.perform(as(me, delete("/api/competitions/" + first.getId() + "/scrap"))).andExpect(status().isOk());
        mvc.perform(as(me, get(COMPETITIONS))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(as(me, post("/api/competitions/" + first.getId() + "/scrap"))).andExpect(status().isOk());
        mvc.perform(as(me, get(COMPETITIONS))).andExpect(status().isOk())
                .andExpect(jsonPath("$.competitions[0].id").value(first.getId()))
                .andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test void rejectsAddingHiddenTeamsButAllowsRemovingExistingScraps() throws Exception {
        Competition published = competition("published", Competition.PublicationStatus.PUBLISHED, "2099-01-01T00:00:00Z");
        Competition archived = competition("archived", Competition.PublicationStatus.ARCHIVED, "2099-01-01T00:00:00Z");
        Team archivedTeam = team(published, "archived team");
        archivedTeam.archive();
        teams.saveAndFlush(archivedTeam);
        Team hiddenTeam = team(archived, "hidden team");
        Team visible = team(published, "visible team");

        for (Team hidden : java.util.List.of(archivedTeam, hiddenTeam)) {
            String path = "/api/teams/" + hidden.getId() + "/scrap";
            mvc.perform(as(me, post(path))).andExpect(status().isNotFound());
            assertThat(teamScraps.existsByUser_IdAndTeam_Id(me.getId(), hidden.getId())).isFalse();

            teamScraps.saveAndFlush(TeamScrap.create(me, hidden));
            mvc.perform(as(me, post(path))).andExpect(status().isNotFound());
            mvc.perform(as(me, delete(path))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.scrapped").value(false));
            assertThat(teamScraps.existsByUser_IdAndTeam_Id(me.getId(), hidden.getId())).isFalse();
        }

        String path = "/api/teams/" + visible.getId() + "/scrap";
        mvc.perform(as(me, post(path))).andExpect(status().isOk())
                .andExpect(jsonPath("$.scrapped").value(true));
        mvc.perform(as(me, delete(path))).andExpect(status().isOk());
    }

    @Test void teamsAreIsolatedOrderedAndPagedIncludingClosedExcludingArchived() throws Exception {
        Competition competition = competition("published", Competition.PublicationStatus.PUBLISHED, "2099-01-01T00:00:00Z");
        Team first = team(competition, "first");
        Team closed = team(competition, "closed");
        closed.closeRecruitment(); teams.saveAndFlush(closed);
        Team archived = team(competition, "archived");
        archived.archive(); teams.saveAndFlush(archived);
        Team others = team(competition, "others");
        teamMembers.saveAndFlush(TeamMember.createLeader(closed.getId(), other.getId()));
        teamScraps.saveAndFlush(TeamScrap.create(me, first));
        teamScraps.saveAndFlush(TeamScrap.create(me, closed));
        teamScraps.saveAndFlush(TeamScrap.create(me, archived));
        teamScraps.saveAndFlush(TeamScrap.create(other, others));

        mvc.perform(as(me, get(TEAMS).param("size", "1"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.teams[0].teamId").value(closed.getId()))
                .andExpect(jsonPath("$.teams[0].status").value("CLOSED"))
                .andExpect(jsonPath("$.teams[0].competitionTitle").value("published"))
                .andExpect(jsonPath("$.teams[0].scrapped").value(true))
                .andExpect(jsonPath("$.teams[0].currentMemberCount").value(1))
                .andExpect(jsonPath("$.totalElements").value(2)).andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.hasNext").value(true));
        mvc.perform(as(me, get("/api/userprofile/me/profile"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.teamScrapCount").value(2));
        mvc.perform(as(me, get(TEAMS).param("size", "1").param("page", "1"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.teams[0].teamId").value(first.getId()))
                .andExpect(jsonPath("$.hasNext").value(false));
        mvc.perform(as(other, get(TEAMS))).andExpect(status().isOk())
                .andExpect(jsonPath("$.teams.length()").value(1))
                .andExpect(jsonPath("$.teams[0].teamId").value(others.getId()));
        mvc.perform(as(me, delete("/api/teams/" + first.getId() + "/scrap"))).andExpect(status().isOk());
        mvc.perform(as(me, get(TEAMS))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(as(me, post("/api/teams/" + first.getId() + "/scrap"))).andExpect(status().isOk());
        mvc.perform(as(me, get(TEAMS))).andExpect(status().isOk())
                .andExpect(jsonPath("$.teams[0].teamId").value(first.getId()))
                .andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test void archivedCompetitionHidesPublicAndScrappedTeamsButExistingMembersCanStillUseThem() throws Exception {
        Competition removed = competition("removed", Competition.PublicationStatus.PUBLISHED, "2099-01-01T00:00:00Z");
        Competition visible = competition("visible", Competition.PublicationStatus.PUBLISHED, "2099-01-01T00:00:00Z");
        Team kept = team(removed, "기존 팀");
        Team otherTeam = team(visible, "다른 공모전 팀");
        teamMembers.saveAndFlush(TeamMember.createMember(kept.getId(), me.getId(), "BACKEND_DEVELOPER"));
        teamScraps.saveAndFlush(TeamScrap.create(me, kept));
        teamScraps.saveAndFlush(TeamScrap.create(me, otherTeam));
        ChatRoom room = chatRooms.saveAndFlush(ChatRoom.createTeamRoom(kept.getId()));
        chatMembers.saveAndFlush(ChatRoomMember.join(room.getId(), me.getId()));

        mvc.perform(as(me, get("/api/teams").param("competitionId", removed.getId().toString())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        removed.archive(); competitions.saveAndFlush(removed);

        mvc.perform(as(me, get("/api/teams").param("competitionId", removed.getId().toString())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.teams.length()").value(0))
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(as(me, get("/api/teams").param("competitionId", visible.getId().toString())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(as(me, get(TEAMS))).andExpect(status().isOk())
                .andExpect(jsonPath("$.teams.length()").value(1))
                .andExpect(jsonPath("$.teams[0].teamId").value(otherTeam.getId()))
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(as(me, get("/api/userprofile/me/profile"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.teamScrapCount").value(1));
        mvc.perform(as(me, get("/api/teams/me"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.teams[0].teamId").value(kept.getId()));
        mvc.perform(as(me, get("/api/teams/" + kept.getId()))).andExpect(status().isOk());
        mvc.perform(as(me, post("/api/chat-rooms/" + room.getId() + "/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientMessageId\":\"550e8400-e29b-41d4-a716-446655440000\",\"content\":\"계속 대화\"}")))
                .andExpect(status().isCreated());
        mvc.perform(as(me, get("/api/chat-rooms/" + room.getId() + "/messages")))
                .andExpect(status().isOk());
        assertThat(teamScraps.existsByUser_IdAndTeam_Id(me.getId(), kept.getId())).isTrue();
    }

    @Test void listQueriesDoNotGrowWithTheNumberOfItems() throws Exception {
        for (int i = 0; i < 10; i++) {
            Competition competition = competition("count-" + i, Competition.PublicationStatus.PUBLISHED,
                    "2099-01-01T00:00:00Z");
            competitionScraps.saveAndFlush(CompetitionScrap.create(me, competition));
            User leader = user("count-leader-" + i);
            Team team = teams.saveAndFlush(Team.create(competition, leader, "count-team-" + i, null,
                    Team.ActivityMode.HYBRID, (short) 4, (short) 1, Team.MeetingPlace.CAMPUS));
            teamScraps.saveAndFlush(TeamScrap.create(me, team));
        }
        var stats = emf.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        try {
            for (String path : new String[]{COMPETITIONS, TEAMS}) {
                stats.clear();
                mvc.perform(as(me, get(path).param("size", "1"))).andExpect(status().isOk());
                long one = stats.getPrepareStatementCount();
                stats.clear();
                mvc.perform(as(me, get(path).param("size", "10"))).andExpect(status().isOk());
                assertThat(stats.getPrepareStatementCount()).as(path).isEqualTo(one);
            }
        } finally {
            stats.setStatisticsEnabled(false);
        }
    }

    @Test void swaggerDocumentsBothNewEndpoints() throws Exception {
        mvc.perform(get("/v3/api-docs").servletPath("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/competitions/scraps/me'].get").exists())
                .andExpect(jsonPath("$.paths['/api/teams/scraps/me'].get").exists());
    }

    @Test void authenticationAndPaginationAreValidated() throws Exception {
        for (String path : new String[]{COMPETITIONS, TEAMS}) {
            mvc.perform(get(path).servletPath(path)).andExpect(status().isUnauthorized());
            mvc.perform(as(me, get(path).param("page", "-1"))).andExpect(status().isBadRequest());
            mvc.perform(as(me, get(path).param("size", "21"))).andExpect(status().isBadRequest());
            mvc.perform(as(me, get(path).param("size", "0"))).andExpect(status().isBadRequest());
            mvc.perform(as(me, get(path).param("page", "2147483647").param("size", "20")))
                    .andExpect(status().isBadRequest());
            mvc.perform(as(me, get(path).param("page", "3"))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(0)).andExpect(jsonPath("$.hasNext").value(false));
        }
    }

    private User user(String name) {
        User user = User.createOAuthUser(name + "@example.com", name, User.OAuthProvider.KAKAO, name);
        user.verifyUniversityEmail(name + "@uos.ac.kr");
        return users.saveAndFlush(user);
    }
    private Competition competition(String title, Competition.PublicationStatus status, String end) {
        return competitions.saveAndFlush(Competition.create(title, Competition.Category.WEB_MOBILE_IT, "주최", "학생", "설명",
                Instant.parse("2019-01-01T00:00:00Z"), Instant.parse(end), status,
                Competition.VerificationStatus.MANUALLY_VERIFIED, null));
    }
    private Team team(Competition competition, String name) {
        return teams.saveAndFlush(Team.create(competition, other, name, null,
                Team.ActivityMode.HYBRID, (short) 4, (short) 1, Team.MeetingPlace.CAMPUS));
    }
    private MockHttpServletRequestBuilder as(User user, MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + jwt.generateAccessToken(user))
                .with(req -> { req.setServletPath(req.getRequestURI()); return req; });
    }
}
