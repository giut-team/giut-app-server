package com.giut.server.profile.service;

import com.giut.server.competition.entity.Competition;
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
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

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
class MyInterestPersistenceTest {

    @Autowired private UserRepository userRepository;
    @Autowired private UserProfileRepository userProfileRepository;
    @Autowired private ProfileTagRepository profileTagRepository;
    @Autowired private UserProfileTagRepository userProfileTagRepository;
    @Autowired private UserProfileService userProfileService;

    @Test
    void returnsOnlyInterestsAsOptionsAndSelection() {
        ProfileTag skill = profileTagRepository.save(ProfileTag.create(ProfileTag.TagType.SKILL, "Python", "python"));
        ProfileTag idea = profileTagRepository.save(ProfileTag.createInterest(Competition.Category.PLANNING_IDEA));
        ProfileTag data = profileTagRepository.save(ProfileTag.createInterest(Competition.Category.AI_DATA));
        User user = userRepository.save(User.createOAuthUser(
                "interest@example.com", "학생", User.OAuthProvider.KAKAO, "interest-user"));
        UserProfile profile = userProfileRepository.save(UserProfile.create(
                user, UserProfile.DepartmentType.DESIGN, UserProfile.ActivityStatus.RESTING,
                (short) 2, null, null, null, false, "[\"DESIGN\"]"));
        userProfileTagRepository.saveAll(List.of(
                UserProfileTag.create(profile, skill), UserProfileTag.create(profile, data)));

        var mine = userProfileService.getMyInterests(user.getId());
        var withoutProfile = userProfileService.getMyInterests(-1L);

        assertThat(mine.maxCount()).isEqualTo(3);
        assertThat(mine.selectedTagIds()).containsExactly(data.getId());
        assertThat(mine.options()).extracting("name").containsExactly("기획/아이디어", "AI/데이터");
        assertThat(withoutProfile.selectedTagIds()).isEmpty();
        assertThat(withoutProfile.options()).isEqualTo(mine.options());
    }
}
