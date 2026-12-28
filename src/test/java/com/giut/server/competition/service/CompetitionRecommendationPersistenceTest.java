package com.giut.server.competition.service;

import com.giut.server.competition.dto.request.RecommendedCompetitionRequest;
import com.giut.server.competition.dto.response.PublicCompetitionResponse;
import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.repository.CompetitionRepository;
import com.giut.server.profile.entity.ProfileTag;
import com.giut.server.profile.entity.UserProfile;
import com.giut.server.profile.entity.UserProfileTag;
import com.giut.server.profile.repository.ProfileTagRepository;
import com.giut.server.profile.repository.UserProfileRepository;
import com.giut.server.profile.repository.UserProfileTagRepository;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

import static com.giut.server.competition.entity.Competition.Category.AI_DATA;
import static com.giut.server.competition.entity.Competition.Category.ETC;
import static com.giut.server.competition.entity.Competition.Category.WEB_MOBILE_IT;
import static com.giut.server.competition.entity.Competition.PublicationStatus.DRAFT;
import static com.giut.server.competition.entity.Competition.PublicationStatus.PUBLISHED;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_context;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
@Transactional
class CompetitionRecommendationPersistenceTest {

    @Autowired private UserRepository userRepository;
    @Autowired private UserProfileRepository userProfileRepository;
    @Autowired private ProfileTagRepository profileTagRepository;
    @Autowired private UserProfileTagRepository userProfileTagRepository;
    @Autowired private CompetitionRepository competitionRepository;
    @Autowired private CompetitionRecommendationService recommendationService;

    @Test
    void recommendsMostViewedCompetitionsOfChosenInterestsOrOfAllWhenNoneIsChosen() {
        Instant open = Instant.now().plusSeconds(3600);
        save("데이터 10", AI_DATA, PUBLISHED, open, 10);
        save("IT 30", WEB_MOBILE_IT, PUBLISHED, open, 30);
        save("데이터 10 최근", AI_DATA, PUBLISHED, open, 10);
        save("기타 50", ETC, PUBLISHED, open, 50);
        save("마감된 데이터", AI_DATA, PUBLISHED, Instant.now().minusSeconds(60), 99);
        save("검토 중인 데이터", AI_DATA, DRAFT, open, 99);
        ProfileTag skill = profileTagRepository.save(ProfileTag.create(ProfileTag.TagType.SKILL, "Python", "python"));
        ProfileTag data = profileTagRepository.save(ProfileTag.createInterest(AI_DATA));
        ProfileTag it = profileTagRepository.save(ProfileTag.createInterest(WEB_MOBILE_IT));

        assertThat(recommendedTitles(saveUserWithTags("two", skill, data, it)))
                .containsExactly("IT 30", "데이터 10 최근", "데이터 10");
        assertThat(recommendedTitles(saveUserWithTags("none", skill)))
                .containsExactly("기타 50", "IT 30", "데이터 10 최근", "데이터 10");
        assertThat(recommendedTitles(saveUser("no-profile").getId()))
                .containsExactly("기타 50", "IT 30", "데이터 10 최근", "데이터 10");
    }

    private List<String> recommendedTitles(Long userId) {
        return recommendationService.getRecommendedCompetitions(userId, new RecommendedCompetitionRequest(null, null))
                .competitions().stream().map(PublicCompetitionResponse::title).toList();
    }

    private void save(String title, Competition.Category category, Competition.PublicationStatus status,
                      Instant endAt, long viewCount) {
        Competition competition = Competition.create(title, category, "주최", "대학생", "소개",
                Instant.now().minusSeconds(7200), endAt, status, Competition.VerificationStatus.UNVERIFIED, null);
        ReflectionTestUtils.setField(competition, "viewCount", viewCount);
        competitionRepository.saveAndFlush(competition);
    }

    private User saveUser(String name) {
        return userRepository.save(User.createOAuthUser(
                name + "@example.com", "학생", User.OAuthProvider.KAKAO, name));
    }

    private Long saveUserWithTags(String name, ProfileTag... tags) {
        UserProfile profile = userProfileRepository.save(UserProfile.create(
                saveUser(name), UserProfile.DepartmentType.DESIGN, UserProfile.ActivityStatus.RESTING,
                (short) 2, null, null, null, false, "[\"DESIGN\"]"));
        for (ProfileTag tag : tags) {
            userProfileTagRepository.save(UserProfileTag.create(profile, tag));
        }
        return profile.getUserId();
    }
}
