package com.giut.server.profile.service;

import com.giut.server.profile.dto.response.CollegeResponse;
import com.giut.server.profile.dto.response.DepartmentResponse;
import com.giut.server.profile.entity.UserProfile.CollegeType;
import com.giut.server.profile.entity.UserProfile.DepartmentType;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.giut.server.profile.entity.UserProfile.CollegeType.*;
import static org.assertj.core.api.Assertions.assertThat;

class DepartmentServiceTest {

    private final DepartmentService service = new DepartmentService();

    @Test
    void groupsEveryDepartmentByCollegeInBrochureOrder() {
        Map<CollegeType, List<String>> expected = new LinkedHashMap<>();
        expected.put(GOVERNMENT_AND_ECONOMICS, List.of("행정학과", "국제관계학과", "경제학부", "사회복지학과", "세무학과"));
        expected.put(BUSINESS_ADMINISTRATION, List.of("경영학부"));
        expected.put(HUMANITIES, List.of("영어영문학과", "국어국문학과", "국사학과", "철학과", "중국어문화학과"));
        expected.put(URBAN_SCIENCE, List.of("도시행정학과", "도시사회학과", "건축학부(건축공학전공)", "건축학부(건축학전공)",
                "도시공학과", "교통공학과", "조경학과", "환경공학부", "공간정보공학과"));
        expected.put(ENGINEERING, List.of("전자전기컴퓨터공학부", "화학공학과", "기계정보공학과", "신소재공학과", "토목공학과"));
        expected.put(NATURAL_SCIENCE, List.of("수학과", "통계학과", "물리학과", "생명과학과", "환경원예학과", "융합응용화학과"));
        expected.put(ARTS_AND_SPORTS, List.of("음악학과", "디자인학과", "조각학과", "스포츠과학과"));
        expected.put(LIBERAL_ARTS_AND_CROSS_DISCIPLINARY_STUDIES, List.of("자유전공학부", "융합전공학부"));
        expected.put(ARTIFICIAL_INTELLIGENCE, List.of("컴퓨터과학부", "인공지능학과", "첨단융합학부"));

        List<CollegeResponse> colleges = service.getDepartments(null).colleges();

        assertThat(colleges).extracting(CollegeResponse::code).containsExactlyElementsOf(expected.keySet());
        colleges.forEach(college -> assertThat(college.departments())
                .extracting(DepartmentResponse::name)
                .as(college.name())
                .containsExactlyElementsOf(expected.get(college.code())));
        assertThat(colleges).flatExtracting(CollegeResponse::departments).hasSize(DepartmentType.values().length);
    }

    @Test
    void returnsOnlyRequestedCollegeInSameShape() {
        List<CollegeResponse> colleges = service.getDepartments(ARTIFICIAL_INTELLIGENCE).colleges();

        assertThat(colleges).singleElement().satisfies(college -> {
            assertThat(college.name()).isEqualTo("인공지능융합대학");
            assertThat(college.departments()).extracting(DepartmentResponse::code).containsExactly(
                    DepartmentType.COMPUTER_SCIENCE, DepartmentType.ARTIFICIAL_INTELLIGENCE, DepartmentType.ADVANCED_CONVERGENCE);
        });
    }
}
