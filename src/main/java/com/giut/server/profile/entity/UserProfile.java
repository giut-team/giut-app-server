package com.giut.server.profile.entity;

import com.giut.server.global.entity.BaseTimeEntity;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.giut.server.user.entity.User;
import jakarta.persistence.*;
import lombok.*;

import java.util.Arrays;
import java.util.List;

@Entity @Table(name = "user_profiles") @Getter @NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserProfile extends BaseTimeEntity {
    /** 고를 수 있는 관심 분야 수. 프로필 등록·수정과 관심 분야 저장 API가 함께 쓴다. */
    public static final int MAX_INTERESTS = 3;

    @Id @Column(name = "user_id")
    private Long userId;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @MapsId
    @JoinColumn(name = "user_id", foreignKey = @ForeignKey(name = "fk_user_profiles_user"))
    private User user;

    @Enumerated(EnumType.STRING) @Column(name = "department_type", nullable = false, length = 50)
    private DepartmentType department;

    @Enumerated(EnumType.STRING) @Column(name = "activity_status", nullable = false, length = 30)
    private ActivityStatus activityStatus;

    private Short grade;

    @Enumerated(EnumType.STRING) @Column(length = 20)
    private Gender gender;

    @Column(name = "profile_image_url", columnDefinition = "text")
    private String profileImageUrl;

    @Column(columnDefinition = "text")
    private String bio;

    @Column(name = "is_searchable", nullable = false)
    private boolean searchable = true;

    /**
     * 검색 조건으로 사용하지 않는 대표 역할은 JSON 배열로 보관한다.
     * 예: ["DEVELOPMENT", "PLANNING"]
     */
    @Column(name = "primary_roles", columnDefinition = "json", nullable = false)
    private String primaryRolesJson;

    public static UserProfile create(
            User user,
            DepartmentType department,
            ActivityStatus activityStatus,
            Short grade,
            Gender gender,
            String profileImageUrl,
            String bio,
            boolean searchable,
            String primaryRolesJson
    ) {
        UserProfile profile = new UserProfile();
        profile.user = user;
        profile.department = department;
        profile.update(
                activityStatus,
                grade,
                gender,
                profileImageUrl,
                bio,
                searchable,
                primaryRolesJson
        );
        return profile;
    }

    // department는 일부러 파라미터에 없다 — 본인이 직접 바꿀 수 없고 changeDepartment()로 관리자만 바꿀 수 있다.
    public void update(
            ActivityStatus activityStatus,
            Short grade,
            Gender gender,
            String profileImageUrl,
            String bio,
            boolean searchable,
            String primaryRolesJson
    ) {
        this.activityStatus = activityStatus;
        this.grade = grade;
        this.gender = gender;
        this.profileImageUrl = profileImageUrl;
        this.bio = bio;
        this.searchable = searchable;
        this.primaryRolesJson = primaryRolesJson;
    }

    public void changeDepartment(DepartmentType department) {
        this.department = java.util.Objects.requireNonNull(department, "학과는 필수입니다.");
    }

    @Getter
    @RequiredArgsConstructor
    public enum CollegeType {
        GOVERNMENT_AND_ECONOMICS("정경대학"),
        BUSINESS_ADMINISTRATION("경영대학"),
        HUMANITIES("인문대학"),
        URBAN_SCIENCE("도시과학대학"),
        ENGINEERING("공과대학"),
        NATURAL_SCIENCE("자연과학대학"),
        ARTS_AND_SPORTS("예술체육대학"),
        LIBERAL_ARTS_AND_CROSS_DISCIPLINARY_STUDIES("자유융합대학"),
        ARTIFICIAL_INTELLIGENCE("인공지능융합대학");

        private final String displayName;
    }

    // 선언 순서가 단과대 안의 학과 표시 순서다.
    @Getter
    @RequiredArgsConstructor
    public enum DepartmentType {
        PUBLIC_ADMINISTRATION("행정학과", CollegeType.GOVERNMENT_AND_ECONOMICS),
        INTERNATIONAL_RELATIONS("국제관계학과", CollegeType.GOVERNMENT_AND_ECONOMICS),
        ECONOMICS("경제학부", CollegeType.GOVERNMENT_AND_ECONOMICS),
        SOCIAL_WELFARE("사회복지학과", CollegeType.GOVERNMENT_AND_ECONOMICS),
        TAXATION("세무학과", CollegeType.GOVERNMENT_AND_ECONOMICS),
        BUSINESS_ADMINISTRATION("경영학부", CollegeType.BUSINESS_ADMINISTRATION),
        ENGLISH_LANGUAGE_AND_LITERATURE("영어영문학과", CollegeType.HUMANITIES),
        KOREAN_LANGUAGE_AND_LITERATURE("국어국문학과", CollegeType.HUMANITIES),
        KOREAN_HISTORY("국사학과", CollegeType.HUMANITIES),
        PHILOSOPHY("철학과", CollegeType.HUMANITIES),
        CHINESE_LANGUAGE_AND_CULTURE("중국어문화학과", CollegeType.HUMANITIES),
        URBAN_ADMINISTRATION("도시행정학과", CollegeType.URBAN_SCIENCE),
        URBAN_SOCIOLOGY("도시사회학과", CollegeType.URBAN_SCIENCE),
        ARCHITECTURAL_ENGINEERING("건축학부(건축공학전공)", CollegeType.URBAN_SCIENCE),
        ARCHITECTURE("건축학부(건축학전공)", CollegeType.URBAN_SCIENCE),
        URBAN_ENGINEERING("도시공학과", CollegeType.URBAN_SCIENCE),
        TRANSPORTATION_ENGINEERING("교통공학과", CollegeType.URBAN_SCIENCE),
        LANDSCAPE_ARCHITECTURE("조경학과", CollegeType.URBAN_SCIENCE),
        ENVIRONMENTAL_ENGINEERING("환경공학부", CollegeType.URBAN_SCIENCE),
        GEOINFORMATICS_ENGINEERING("공간정보공학과", CollegeType.URBAN_SCIENCE),
        ELECTRICAL_AND_COMPUTER_ENGINEERING("전자전기컴퓨터공학부", CollegeType.ENGINEERING),
        CHEMICAL_ENGINEERING("화학공학과", CollegeType.ENGINEERING),
        MECHANICAL_AND_INFORMATION_ENGINEERING("기계정보공학과", CollegeType.ENGINEERING),
        MATERIALS_SCIENCE_AND_ENGINEERING("신소재공학과", CollegeType.ENGINEERING),
        CIVIL_ENGINEERING("토목공학과", CollegeType.ENGINEERING),
        MATHEMATICS("수학과", CollegeType.NATURAL_SCIENCE),
        STATISTICS("통계학과", CollegeType.NATURAL_SCIENCE),
        PHYSICS("물리학과", CollegeType.NATURAL_SCIENCE),
        LIFE_SCIENCE("생명과학과", CollegeType.NATURAL_SCIENCE),
        ENVIRONMENTAL_HORTICULTURE("환경원예학과", CollegeType.NATURAL_SCIENCE),
        CONVERGENCE_APPLIED_CHEMISTRY("융합응용화학과", CollegeType.NATURAL_SCIENCE),
        MUSIC("음악학과", CollegeType.ARTS_AND_SPORTS),
        DESIGN("디자인학과", CollegeType.ARTS_AND_SPORTS),
        SCULPTURE("조각학과", CollegeType.ARTS_AND_SPORTS),
        SPORTS_SCIENCE("스포츠과학과", CollegeType.ARTS_AND_SPORTS),
        LIBERAL_STUDIES("자유전공학부", CollegeType.LIBERAL_ARTS_AND_CROSS_DISCIPLINARY_STUDIES),
        CONVERGENCE_STUDIES("융합전공학부", CollegeType.LIBERAL_ARTS_AND_CROSS_DISCIPLINARY_STUDIES),
        COMPUTER_SCIENCE("컴퓨터과학부", CollegeType.ARTIFICIAL_INTELLIGENCE),
        ARTIFICIAL_INTELLIGENCE("인공지능학과", CollegeType.ARTIFICIAL_INTELLIGENCE),
        ADVANCED_CONVERGENCE("첨단융합학부", CollegeType.ARTIFICIAL_INTELLIGENCE);

        private final String displayName;
        private final CollegeType college;

        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        public static DepartmentType from(String value) {
            return Arrays.stream(values())
                    .filter(department -> department.displayName.equals(value) || department.name().equals(value))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("지원하지 않는 학과입니다: " + value));
        }

        /** 학과명에 검색어가 들어간 학과를 찾는다. */
        public static List<DepartmentType> searchByName(String keyword) {
            return Arrays.stream(values())
                    .filter(department -> department.displayName.contains(keyword))
                    .toList();
        }
    }

    public enum Gender { MALE, FEMALE }

    @Getter
    @RequiredArgsConstructor
    public enum ActivityStatus {
        LOOKING_FOR_TEAM("팀 찾는 중"),
        OPEN_TO_OFFERS("프로필 쓰는 중"),
        RESTING("지금은 쉬는 중");

        private final String displayName;
    }

}
