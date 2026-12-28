package com.giut.server.profile.service;

import com.giut.server.competition.entity.Competition;
import com.giut.server.global.exception.ForbiddenException;
import com.giut.server.global.exception.ResourceNotFoundException;
import com.giut.server.profile.entity.ProfileTag;
import com.giut.server.profile.entity.UserProfile;
import com.giut.server.profile.entity.UserProfileTag;
import com.giut.server.profile.repository.ProfileTagRepository;
import com.giut.server.profile.repository.UserProfileRepository;
import com.giut.server.profile.repository.UserProfileTagRepository;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
    @Autowired private EntityManager entityManager;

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

    @Test
    void replacesOnlyMyInterestsAndClearsThemWithEmptyList() {
        ProfileTag skill = saveSkill();
        ProfileTag idea = saveInterest(Competition.Category.PLANNING_IDEA);
        ProfileTag data = saveInterest(Competition.Category.AI_DATA);
        ProfileTag it = saveInterest(Competition.Category.WEB_MOBILE_IT);
        Long me = saveUserWithTags("me", skill, idea, data);
        Long other = saveUserWithTags("other", skill, idea, data);

        var saved = userProfileService.updateMyInterests(me, List.of(data.getId(), it.getId()));

        assertThat(saved.selectedTagIds()).containsExactly(data.getId(), it.getId());
        assertThat(savedTagIds(me)).containsExactlyInAnyOrder(skill.getId(), data.getId(), it.getId());
        assertThat(savedTagIds(other)).containsExactlyInAnyOrder(skill.getId(), idea.getId(), data.getId());

        assertThat(userProfileService.updateMyInterests(me, List.of()).selectedTagIds()).isEmpty();
        assertThat(savedTagIds(me)).containsExactly(skill.getId());
        assertThat(savedTagIds(other)).containsExactlyInAnyOrder(skill.getId(), idea.getId(), data.getId());
    }

    @Test
    void keepsSelectionWhenRequestedTagsAreInvalid() {
        ProfileTag skill = saveSkill();
        ProfileTag idea = saveInterest(Competition.Category.PLANNING_IDEA);
        ProfileTag data = saveInterest(Competition.Category.AI_DATA);
        Long me = saveUserWithTags("me", skill, data);

        for (List<Long> invalid : List.of(
                List.of(idea.getId(), idea.getId()),
                List.of(idea.getId(), -1L),
                List.of(idea.getId(), skill.getId()))) {
            assertThatThrownBy(() -> userProfileService.updateMyInterests(me, invalid))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(savedTagIds(me)).containsExactlyInAnyOrder(skill.getId(), data.getId());
        }
    }

    @Test
    void rejectsUserWithoutProfileAndWithdrawnUser() {
        ProfileTag data = saveInterest(Competition.Category.AI_DATA);
        Long withoutProfile = saveUser("no-profile").getId();
        Long withdrawn = saveUserWithTags("withdrawn");
        userRepository.findById(withdrawn).orElseThrow().withdraw();
        entityManager.flush();
        entityManager.clear();

        assertThatThrownBy(() -> userProfileService.updateMyInterests(withoutProfile, List.of(data.getId())))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("관심 분야를 저장하려면 프로필을 먼저 등록해 주세요.");
        assertThatThrownBy(() -> userProfileService.updateMyInterests(withdrawn, List.of(data.getId())))
                .isInstanceOf(ForbiddenException.class);
        assertThat(savedTagIds(withdrawn)).isEmpty();
    }

    private ProfileTag saveSkill() {
        return profileTagRepository.save(ProfileTag.create(ProfileTag.TagType.SKILL, "Python", "python"));
    }

    private ProfileTag saveInterest(Competition.Category category) {
        return profileTagRepository.save(ProfileTag.createInterest(category));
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
        entityManager.flush();
        entityManager.clear();
        return profile.getUserId();
    }

    /** 영속성 컨텍스트에 남은 값이 아니라 DB에 저장된 값을 읽는다. */
    private List<Long> savedTagIds(Long userId) {
        entityManager.flush();
        entityManager.clear();
        return userProfileTagRepository.findAllByProfile_UserId(userId).stream()
                .map(userProfileTag -> userProfileTag.getTag().getId())
                .toList();
    }
}
