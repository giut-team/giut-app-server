package com.giut.server.profile.dto.request;

import jakarta.validation.Validation;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** 학년은 1~4, 5(5학년 이상), 6(졸업)이다. 등록·수정 요청의 범위가 따로 바뀌지 않게 같은 경계를 확인한다. */
class ProfileWriteRequestGradeTest {

    @ParameterizedTest
    @ValueSource(classes = {PutMyProfileRequest.class, UpdateMyProfileRequest.class})
    void acceptsGradeFromFirstYearToGraduated(Class<?> requestType) {
        assertThat(gradeViolationCount(requestType, (short) 1)).isZero();
        assertThat(gradeViolationCount(requestType, (short) 6)).isZero();
    }

    @ParameterizedTest
    @ValueSource(classes = {PutMyProfileRequest.class, UpdateMyProfileRequest.class})
    void rejectsGradeOutsideFirstYearToGraduated(Class<?> requestType) {
        assertThat(gradeViolationCount(requestType, (short) 0)).isPositive();
        assertThat(gradeViolationCount(requestType, (short) 7)).isPositive();
    }

    private static int gradeViolationCount(Class<?> requestType, short grade) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            return factory.getValidator().validateValue(requestType, "grade", grade).size();
        }
    }
}
