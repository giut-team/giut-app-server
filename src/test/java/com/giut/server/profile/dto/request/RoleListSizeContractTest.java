package com.giut.server.profile.dto.request;

import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.media.Schema;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 역할 목록의 허용 개수가 서버 검증과 Swagger 문서에서 서로 달라지지 않게 함께 확인한다. */
class RoleListSizeContractTest {

    @ParameterizedTest
    @CsvSource({
            "CreateSkillTagRequest, relatedRoleCodes, 3",
            "PutMyProfileRequest, primaryRoles, 4",
            "PutMyProfileRequest, roles, 3",
            "UpdateMyProfileRequest, primaryRoles, 4",
            "UpdateMyProfileRequest, roles, 3",
            "UpsertPortfolioItemRequest, roles, 3"
    })
    void swaggerShowsRequiredListWithSizeRange(String requestName, String field, int max) throws Exception {
        for (boolean openApi31 : new boolean[]{false, true}) {
            Schema<?> request = ModelConverters.getInstance(openApi31).read(requestType(requestName)).get(requestName);
            Schema<?> roles = request.getProperties().get(field);

            assertThat(roles.getMinItems()).isEqualTo(1);
            assertThat(roles.getMaxItems()).isEqualTo(max);
            assertThat(request.getRequired()).contains(field);
        }
    }

    @ParameterizedTest
    @CsvSource({
            "CreateSkillTagRequest, relatedRoleCodes, 3",
            "PutMyProfileRequest, primaryRoles, 4",
            "PutMyProfileRequest, roles, 3",
            "UpdateMyProfileRequest, primaryRoles, 4",
            "UpdateMyProfileRequest, roles, 3",
            "UpsertPortfolioItemRequest, roles, 3"
    })
    void serverAcceptsOnlySizeRangeWithSingleMessage(String requestName, String field, int max) throws Exception {
        Class<?> requestType = requestType(requestName);
        String sizeMessage = "1개 이상 " + max + "개 이하로 선택해야 합니다.";

        assertThat(messages(requestType, field, roles(1))).isEmpty();
        assertThat(messages(requestType, field, roles(max))).isEmpty();
        assertThat(messages(requestType, field, null)).singleElement().asString().endsWith("은 1개 이상 선택해야 합니다.");
        assertThat(messages(requestType, field, roles(0))).singleElement().asString().endsWith(sizeMessage);
        assertThat(messages(requestType, field, roles(max + 1))).singleElement().asString().endsWith(sizeMessage);
    }

    private static Class<?> requestType(String name) throws ClassNotFoundException {
        return Class.forName(RoleListSizeContractTest.class.getPackageName() + "." + name);
    }

    private static List<String> roles(int count) {
        return Collections.nCopies(count, "BACKEND_DEVELOPER");
    }

    private static <T> List<String> messages(Class<T> requestType, String field, List<String> value) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            return factory.getValidator().validateValue(requestType, field, value).stream()
                    .map(ConstraintViolation::getMessage)
                    .toList();
        }
    }
}
