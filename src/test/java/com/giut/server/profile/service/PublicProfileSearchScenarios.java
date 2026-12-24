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
    private ProfileTag react;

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
        react = tag("React");

        actor = user("actor", DepartmentType.COMPUTER_SCIENCE, 3, backend, java);
        computer3 = user("computer3", DepartmentType.COMPUTER_SCIENCE, 3, backend, react);
        computer4 = user("computer4", DepartmentType.COMPUTER_SCIENCE, 4, frontend, java);
        economics3 = user("economics3", DepartmentType.ECONOMICS, 3, backend, java);
        design1 = user("design1", DepartmentType.DESIGN, 1, frontend, react);
        noGrade = user("no-grade", DepartmentType.DESIGN, null, frontend, react);
        // 모든 필터에 맞지만 한 명은 내가, 한 명은 나를 차단했다.
        em.persist(UserBlock.create(actor, user("blocked", DepartmentType.COMPUTER_SCIENCE, 3, backend, java)));
        em.persist(UserBlock.create(user("blocker", DepartmentType.ECONOMICS, 4, backend, java), actor));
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

    @Test
    void keywordFindsEachTargetIgnoringCaseAndSurroundingSpaces() throws Exception {
        User electrical = user("electrical", DepartmentType.ELECTRICAL_AND_COMPUTER_ENGINEERING, 2, backend, java);
        User writer = user("writer", DepartmentType.ECONOMICS, 2, backend, java, tag(ProfileTag.TagType.INTEREST, "Fintech"));
        change(writer, "bio", "Campus 지도를 만들어요");

        for (String nickname : new String[]{"economics", "ECONOMICS"}) {
            expectProfiles("keyword=" + nickname, economics3);
        }
        expectProfiles("keyword=컴퓨터", electrical, computer4, computer3);
        for (String bio : new String[]{"campus", "CAMPUS", "지도"}) {
            expectProfiles("keyword=" + bio, writer);
        }
        for (String skill : new String[]{"react", "REACT", "  React  "}) {
            expectProfiles("keyword=" + skill, noGrade, design1, computer3);
        }
        expectNoProfiles("keyword=fintech");
    }

    @Test
    void keywordTreatsLikeSymbolsAsPlainCharacters() throws Exception {
        User percent = user("percent", DepartmentType.DESIGN, 2, backend, java);
        User underscore = user("underscore", DepartmentType.DESIGN, 2, backend, java);
        User exclamation = user("exclamation", DepartmentType.DESIGN, 2, backend, java);
        change(percent, "bio", "달성률 100%");
        change(underscore, "bio", "snake_case");
        change(exclamation, "bio", "반가워요!");

        expectProfiles("keyword=%", percent);
        expectProfiles("keyword=100%", percent);
        expectProfiles("keyword=_", underscore);
        expectProfiles("keyword=!", exclamation);
        expectNoProfiles("keyword=달%100");
        expectNoProfiles("keyword=sn_ke");
    }

    @Test
    void keywordCombinesWithFiltersAndNeverShowsHiddenProfiles() throws Exception {
        change(user("react-private", DepartmentType.COMPUTER_SCIENCE, 3, backend, react), "searchable", false);
        change(user("react-resting", DepartmentType.COMPUTER_SCIENCE, 3, backend, react),
                "activityStatus", UserProfile.ActivityStatus.RESTING);
        user("react-withdrawn", DepartmentType.COMPUTER_SCIENCE, 3, backend, react).withdraw();

        // 닉네임, 학과명, 소개, 기술 스택 순서. 차단 관계인 두 사람도 네 곳에서 검색어가 맞는다.
        expectNoProfiles("keyword=block");
        expectProfiles("keyword=컴퓨터", computer4, computer3);
        expectProfiles("keyword=경제", economics3);
        expectProfiles("keyword=소개", noGrade, design1, economics3, computer4, computer3);
        expectProfiles("keyword=java", economics3, computer4);
        expectProfiles("keyword=react", noGrade, design1, computer3);

        expectProfiles("keyword=react&grade=1&grade=3", design1, computer3);
        expectProfiles("keyword=react&department=DESIGN&role=FRONTEND_DEVELOPER&grade=1", design1);
        expectNoProfiles("keyword=컴퓨터&department=ECONOMICS");
        expectNoProfiles("keyword=react&skillTagId=" + java.getId());
    }

    @Test
    void keywordTotalsCountProfileWithSeveralMatchingSkillsOnce() throws Exception {
        User several = user("several", DepartmentType.DESIGN, 2, backend, react, tag("React Native"), tag("React Query"));

        search("keyword=react&size=2").andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles[*].userId", contains(ids(several, noGrade))))
                .andExpect(jsonPath("$.totalElements").value(4))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.hasNext").value(true));
        search("keyword=react&size=2&page=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles[*].userId", contains(ids(design1, computer3))))
                .andExpect(jsonPath("$.totalElements").value(4))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    void blankKeywordDoesNotFilterAndLengthIsLimited() throws Exception {
        for (String query : new String[]{"keyword=", "keyword=   "}) {
            expectProfiles(query, noGrade, design1, economics3, computer4, computer3);
        }
        expectNoProfiles("keyword=" + "가".repeat(100));
        search("keyword=" + "가".repeat(101)).andExpect(status().isBadRequest());
    }

    private void expectNoProfiles(String query) throws Exception {
        search(query).andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles").isEmpty())
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    private void expectProfiles(String query, User... expected) throws Exception {
        search(query).andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles[*].userId", contains(ids(expected))))
                .andExpect(jsonPath("$.totalElements").value(expected.length))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    private ResultActions search(String query) throws Exception {
        saveTestData();
        return mvc.perform(get("/api/profile?" + query)
                .header("Authorization", "Bearer " + jwt.generateAccessToken(actor))
                .with(request -> {
                    request.setServletPath(request.getRequestURI());
                    return request;
                }));
    }

    /** H2는 엔티티로 넣은 JSON을 문자열로 저장하므로 대표 역할을 배열로 다시 넣는다. */
    private void saveTestData() {
        em.flush();
        em.createNativeQuery("UPDATE user_profiles SET primary_roles = JSON_ARRAY('DEVELOPMENT')").executeUpdate();
        em.clear();
    }

    private Object[] ids(User... users) {
        return Arrays.stream(users).map(user -> user.getId().intValue()).toArray();
    }

    private User user(String name, DepartmentType department, Integer grade, ProfileRole role, ProfileTag... tags) {
        User user = User.createOAuthUser(name + "@example.com", name, User.OAuthProvider.KAKAO, name);
        user.verifyUniversityEmail(name + "@uos.ac.kr");
        em.persist(user);
        UserProfile profile = UserProfile.create(user, department, UserProfile.ActivityStatus.LOOKING_FOR_TEAM,
                grade == null ? null : grade.shortValue(), null, null, "소개", true, "[]");
        em.persist(profile);
        em.persist(UserProfileRole.create(profile, role));
        for (ProfileTag tag : tags) {
            em.persist(UserProfileTag.create(profile, tag));
        }
        return user;
    }

    private void change(User user, String field, Object value) {
        ReflectionTestUtils.setField(em.find(UserProfile.class, user.getId()), field, value);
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
        return tag(ProfileTag.TagType.SKILL, name);
    }

    private ProfileTag tag(ProfileTag.TagType type, String name) {
        ProfileTag tag = ProfileTag.create(type, name, name.toLowerCase());
        em.persist(tag);
        return tag;
    }
}
