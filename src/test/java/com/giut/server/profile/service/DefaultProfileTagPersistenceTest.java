package com.giut.server.profile.service;

import com.giut.server.auth.security.JwtProvider;
import com.giut.server.competition.entity.Competition;
import com.giut.server.profile.entity.ProfileRole;
import com.giut.server.profile.entity.ProfileTag;
import com.giut.server.profile.repository.ProfileRoleRepository;
import com.giut.server.profile.repository.ProfileRoleSkillTagRepository;
import com.giut.server.profile.repository.ProfileTagRepository;
import com.giut.server.profile.seed.DefaultSkillTagCatalog;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
class DefaultProfileTagPersistenceTest {

    @Autowired private UserRepository userRepository;
    @Autowired private ProfileRoleRepository roleRepository;
    @Autowired private ProfileTagRepository tagRepository;
    @Autowired private ProfileRoleSkillTagRepository linkRepository;
    @Autowired private DefaultSkillTagCatalog skillCatalog;
    @Autowired private DefaultSkillTagService skillService;
    @Autowired private DefaultProfileTagService service;
    @Autowired private EntityManager entityManager;
    @Autowired private JwtProvider jwtProvider;
    @Autowired private WebApplicationContext context;

    private User admin;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        admin = userRepository.saveAndFlush(User.createAdmin("tag-seed-admin@example.com", "hash", "관리자"));
        var roles = skillCatalog.skills().stream().flatMap(skill -> skill.relatedRoleCodes().stream())
                .distinct().map(code -> {
                    ProfileRole role = BeanUtils.instantiateClass(ProfileRole.class);
                    ReflectionTestUtils.setField(role, "code", code);
                    ReflectionTestUtils.setField(role, "name", code);
                    ReflectionTestUtils.setField(role, "primaryRole", ProfileRole.PrimaryRole.DEVELOPMENT);
                    ReflectionTestUtils.setField(role, "displayOrder", 1);
                    return role;
                }).toList();
        roleRepository.saveAllAndFlush(roles);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    @Timeout(30)
    void fillsMissingTypesAlongsideExistingSkillsAndAllReadApisRespond() throws Exception {
        var originalSkills = skillService.seedDefaults(admin.getId());
        String token = jwtProvider.generateAccessToken(admin);
        mockMvc.perform(get("/api/profile/tags").param("type", "INTEREST")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());

        var first = service.seedDefaults(admin.getId());
        entityManager.flush();
        entityManager.clear();
        long linkCount = linkRepository.count();
        var repeated = service.seedDefaults(admin.getId());

        assertThat(first.createdCount()).isZero();
        assertThat(first.existingCount()).isEqualTo(60);
        assertThat(first.skillTagIds()).containsExactlyElementsOf(originalSkills.skillTagIds());
        assertThat(first.interestTags().createdCount()).isEqualTo(14);
        assertThat(repeated.interestTags().createdCount()).isZero();
        assertThat(repeated.interestTags().existingCount()).isEqualTo(14);
        assertThat(repeated.interestTags().tagIds()).containsExactlyElementsOf(first.interestTags().tagIds());
        assertThat(tagRepository.count()).isEqualTo(74);
        assertThat(linkRepository.count()).isEqualTo(linkCount);

        assertReadWorks(token, "SKILL", 60);
        assertReadWorks(token, "INTEREST", 14);
    }

    @Test
    void keepsExistingNamesIdsAndCustomTags() {
        ProfileTag renamed = ProfileTag.createInterest(Competition.Category.AI_DATA);
        ReflectionTestUtils.setField(renamed, "name", "인공지능");
        ReflectionTestUtils.setField(renamed, "normalizedName", "인공지능");
        ProfileTag existing = tagRepository.saveAndFlush(renamed);
        ProfileTag custom = tagRepository.saveAndFlush(ProfileTag.create(ProfileTag.TagType.INTEREST, "개인활동", "개인활동"));

        var response = service.seedDefaults(admin.getId());
        entityManager.flush();
        entityManager.clear();

        assertThat(response.interestTags().createdCount()).isEqualTo(13);
        assertThat(response.interestTags().existingCount()).isEqualTo(1);
        assertThat(response.interestTags().tagIds()).contains(existing.getId());
        assertThat(tagRepository.findById(existing.getId()).orElseThrow().getName()).isEqualTo("인공지능");
        assertThat(tagRepository.findById(custom.getId()).orElseThrow().getName()).isEqualTo("개인활동");
        assertThat(tagRepository.count()).isEqualTo(75);
    }

    @Test
    void addsOnlyTheTwentyNewSkillsWhenTheFirstFortyAlreadyExist() {
        List<ProfileTag> existing = tagRepository.saveAllAndFlush(skillCatalog.skills().subList(0, 40).stream()
                .map(skill -> skill.name().toLowerCase(Locale.ROOT))
                .map(name -> ProfileTag.create(ProfileTag.TagType.SKILL, name, name))
                .toList());
        List<Long> existingIds = existing.stream().map(ProfileTag::getId).toList();
        List<String> existingNames = existing.stream().map(ProfileTag::getName).toList();

        var response = service.seedDefaults(admin.getId());
        entityManager.flush();
        entityManager.clear();

        assertThat(response.createdCount()).isEqualTo(20);
        assertThat(response.existingCount()).isEqualTo(40);
        assertThat(response.skillTagIds()).hasSize(60).doesNotHaveDuplicates().startsWith(existingIds.toArray(Long[]::new));
        assertThat(tagRepository.findAllByTagTypeOrderByIdAsc(ProfileTag.TagType.SKILL).subList(0, 40))
                .extracting(ProfileTag::getName).containsExactlyElementsOf(existingNames);
    }

    @Test
    void directSkillCreationIsNotFoundAndHiddenFromDocsWhileCustomTagsStayReadable() throws Exception {
        User student = User.createOAuthUser("tag-student@example.com", "학생", User.OAuthProvider.KAKAO, "tag-student");
        student.verifyUniversityEmail("tag-student@uos.ac.kr");
        String token = jwtProvider.generateAccessToken(userRepository.saveAndFlush(student));
        service.seedDefaults(admin.getId());
        tagRepository.saveAndFlush(ProfileTag.create(ProfileTag.TagType.SKILL, "Svelte", "svelte"));
        long tagCount = tagRepository.count();

        // 학교 인증 필터가 servletPath로 판단하므로 실제 서버처럼 채운다.
        mockMvc.perform(post("/api/profile/tags/skills").servletPath("/api/profile/tags/skills")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Elm\",\"relatedRoleCodes\":[\"FRONTEND_DEVELOPER\"]}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));
        assertThat(tagRepository.count()).isEqualTo(tagCount);

        mockMvc.perform(get("/api/profile/tags").servletPath("/api/profile/tags").param("type", "SKILL")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tags.length()").value(61))
                .andExpect(jsonPath("$.tags[?(@.name == 'Svelte')]").isNotEmpty());

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/profile/tags'].get").exists())
                .andExpect(jsonPath("$.paths['/api/profile/tags/skills']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/admin/profile/tags/skills/defaults'].post").exists());
    }

    @Test
    void missingRolesPreventEveryTagTypeFromBeingWritten() {
        roleRepository.deleteAllInBatch();
        entityManager.clear();

        assertThatThrownBy(() -> service.seedDefaults(admin.getId()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("기본 역할을 먼저 등록");
        assertThat(tagRepository.count()).isZero();
    }

    private void assertReadWorks(String token, String type, int expectedCount) throws Exception {
        mockMvc.perform(get("/api/profile/tags").param("type", type)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value(type))
                .andExpect(jsonPath("$.tags.length()").value(expectedCount));
    }
}
