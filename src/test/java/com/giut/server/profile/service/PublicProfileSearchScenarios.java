package com.giut.server.profile.service;

import com.giut.server.auth.security.JwtProvider;
import com.giut.server.profile.entity.ProfileRole;
import com.giut.server.profile.entity.ProfileTag;
import com.giut.server.profile.entity.UserProfile;
import com.giut.server.profile.entity.UserProfile.DepartmentType;
import com.giut.server.profile.entity.UserProfileRole;
import com.giut.server.profile.entity.UserProfileTag;
import com.giut.server.user.entity.User;
import com.giut.server.user.entity.UserBlock;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.Arrays;

import static org.hamcrest.Matchers.contains;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 공개 프로필 목록의 필터를 실제 요청으로 검증한다. H2와 MySQL 하위 클래스가 같은 시나리오를 실행한다. */
@Transactional
abstract class PublicProfileSearchScenarios {

    @Autowired protected EntityManager em;
    @Autowired private JwtProvider jwt;
    @Autowired private WebApplicationContext context;

    private MockMvc mvc;
    private User actor;
    private User computer3;
    private User computer4;
    private User economics3;
    private User design1;
    private User noGrade;
    private ProfileRole backend;
    private ProfileTag java;

    /** 데이터를 넣기 전에 DB별로 필요한 준비를 한다. */
    protected void prepareDatabase() {
    }

    @BeforeEach
    void setUp() {
        prepareDatabase();
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        backend = role("BACKEND_DEVELOPER");
        ProfileRole frontend = role("FRONTEND_DEVELOPER");
        java = tag("Java");
        ProfileTag react = tag("React");

        actor = user("actor", DepartmentType.COMPUTER_SCIENCE, 3, backend, java);
        computer3 = user("computer3", DepartmentType.COMPUTER_SCIENCE, 3, backend, react);
        computer4 = user("computer4", DepartmentType.COMPUTER_SCIENCE, 4, frontend, java);
        economics3 = user("economics3", DepartmentType.ECONOMICS, 3, backend, java);
        design1 = user("design1", DepartmentType.DESIGN, 1, frontend, react);
        noGrade = user("no-grade", DepartmentType.DESIGN, null, frontend, react);
        // 모든 필터에 맞지만 한 명은 내가, 한 명은 나를 차단했다.
        em.persist(UserBlock.create(actor, user("blocked", DepartmentType.COMPUTER_SCIENCE, 3, backend, java)));
        em.persist(UserBlock.create(user("blocker", DepartmentType.ECONOMICS, 4, backend, java), actor));
        em.flush();
        em.createNativeQuery("UPDATE user_profiles SET primary_roles = JSON_ARRAY('DEVELOPMENT')").executeUpdate();
        em.clear();
    }

    @Test
    void multipleGradesAndDepartmentsMatchAnyValueAndCombineWithAnd() throws Exception {
        expectProfiles("grade=3&grade=4", economics3, computer4, computer3);
        expectProfiles("grade=3", economics3, computer3);
        expectProfiles("department=COMPUTER_SCIENCE&department=경제학부", economics3, computer4, computer3);
        expectProfiles("department=경제학부", economics3);
        expectProfiles("grade=1&grade=3&department=COMPUTER_SCIENCE&department=DESIGN", design1, computer3);
    }

    @Test
    void missingOrBlankGradeAndDepartmentDoNotFilter() throws Exception {
        for (String query : new String[]{"", "grade=", "department=", "grade=&department="}) {
            expectProfiles(query, noGrade, design1, economics3, computer4, computer3);
        }
        expectProfiles("grade=&grade=4&department=&department=COMPUTER_SCIENCE", computer4);
    }

    @Test
    void skippedIndexesAreIgnoredLikeBlankValues() throws Exception {
        expectProfiles("department[1]=COMPUTER_SCIENCE", computer4, computer3);
        expectProfiles("grade[1]=3", economics3, computer3);
        expectProfiles("department[1]=COMPUTER_SCIENCE&grade[2]=3", computer3);
        search("grade[1]=9").andExpect(status().isBadRequest());
        search("department[1]=없는학과").andExpect(status().isBadRequest());
    }

    @Test
    void repeatedValuesMatchLikeSingleValue() throws Exception {
        expectProfiles("grade=3&grade=3", economics3, computer3);
        expectProfiles("department=COMPUTER_SCIENCE&department=컴퓨터과학부", computer4, computer3);
        expectProfiles("grade=3&grade=3&department=COMPUTER_SCIENCE&department=컴퓨터과학부", computer3);
    }

    @Test
    void roleAndSkillTagFiltersReturnOnlyMatchingProfiles() throws Exception {
        expectProfiles("role=BACKEND_DEVELOPER", economics3, computer3);
        expectProfiles("skillTagId=" + java.getId(), economics3, computer4);
        expectProfiles("primaryRole=DEVELOPMENT&role=BACKEND_DEVELOPER&skillTagId=" + java.getId()
                + "&grade=3&grade=4&department=ECONOMICS&department=COMPUTER_SCIENCE", economics3);
    }

    @Test
    void totalsAndNextPageFollowFilters() throws Exception {
        String path = "size=2&grade=3&grade=4&department=COMPUTER_SCIENCE&department=ECONOMICS";
        search(path).andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles[*].userId", contains(ids(economics3, computer4))))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.hasNext").value(true));
        search(path + "&page=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles[*].userId", contains(ids(computer3))))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    void rejectsUnsupportedValuesAndTooLargePage() throws Exception {
        search("page=1000&size=20").andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles").isEmpty())
                .andExpect(jsonPath("$.totalElements").value(5));
        for (String query : new String[]{"grade=3&grade=9", "department=COMPUTER_SCIENCE&department=없는학과",
                "page=200000000&size=20"}) {
            search(query).andExpect(status().isBadRequest());
        }
    }

    private void expectProfiles(String query, User... expected) throws Exception {
        search(query).andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles[*].userId", contains(ids(expected))))
                .andExpect(jsonPath("$.totalElements").value(expected.length))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    private ResultActions search(String query) throws Exception {
        return mvc.perform(get("/api/profile?" + query)
                .header("Authorization", "Bearer " + jwt.generateAccessToken(actor))
                .with(request -> {
                    request.setServletPath(request.getRequestURI());
                    return request;
                }));
    }

    private Object[] ids(User... users) {
        return Arrays.stream(users).map(user -> user.getId().intValue()).toArray();
    }

    private User user(String name, DepartmentType department, Integer grade, ProfileRole role, ProfileTag tag) {
        User user = User.createOAuthUser(name + "@example.com", name, User.OAuthProvider.KAKAO, name);
        user.verifyUniversityEmail(name + "@uos.ac.kr");
        em.persist(user);
        UserProfile profile = UserProfile.create(user, department, UserProfile.ActivityStatus.LOOKING_FOR_TEAM,
                grade == null ? null : grade.shortValue(), null, null, "소개", true, "[]");
        em.persist(profile);
        em.persist(UserProfileRole.create(profile, role));
        em.persist(UserProfileTag.create(profile, tag));
        return user;
    }

    private ProfileRole role(String code) {
        ProfileRole role = BeanUtils.instantiateClass(ProfileRole.class);
        ReflectionTestUtils.setField(role, "primaryRole", ProfileRole.PrimaryRole.DEVELOPMENT);
        ReflectionTestUtils.setField(role, "code", code);
        ReflectionTestUtils.setField(role, "name", code);
        em.persist(role);
        return role;
    }

    private ProfileTag tag(String name) {
        ProfileTag tag = ProfileTag.create(ProfileTag.TagType.SKILL, name, name.toLowerCase());
        em.persist(tag);
        return tag;
    }
}
