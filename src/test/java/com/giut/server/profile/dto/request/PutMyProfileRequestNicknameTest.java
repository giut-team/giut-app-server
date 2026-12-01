package com.giut.server.profile.dto.request;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.giut.server.profile.entity.UserProfile;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PutMyProfileRequestNicknameTest {

    @ParameterizedTest
    @ValueSource(strings = {"\n 홍길동\u3000", "\u00A0홍길동\u00A0", "홍\t길동", "홍\n길동", "홍\r\n길동"})
    void normalizesNicknameBeforeValidation(String nickname) {
        var request = requestWithNickname(nickname);

        assertThat(request.nickname()).isEqualTo("홍길동");
        assertThat(nicknameViolationCount(request)).isZero();
    }

    @Test
    void keepsSpacesWithinNickname() {
        var request = requestWithNickname(" Mary Jane ");

        assertThat(request.nickname()).isEqualTo("Mary Jane");
        assertThat(nicknameViolationCount(request)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"nickname\":null}"})
    void acceptsOmittedOrNullNickname(String json) throws Exception {
        var request = new ObjectMapper().readValue(json, PutMyProfileRequest.class);

        assertThat(request.nickname()).isNull();
        assertThat(nicknameViolationCount(request)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\u3000", "\u00A0", "\t\n", "\u00A0\t\r\n"})
    void rejectsNicknameThatIsEmptyAfterNormalization(String nickname) {
        assertThat(nicknameViolationCount(requestWithNickname(nickname))).isPositive();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\0", "홍\0길동", "홍\u0080길동"})
    void rejectsRemainingControlCharacters(String nickname) {
        assertThat(nicknameViolationCount(requestWithNickname(nickname))).isPositive();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u200B", "홍\u200E길동", "홍\u202E길동", "홍\u200D길동", "\uFEFF"})
    void rejectsFormatCharacters(String nickname) {
        assertThat(nicknameViolationCount(requestWithNickname(nickname))).isPositive();
    }

    @Test
    void limitsNicknameToUsersColumnLength() {
        assertThat(nicknameViolationCount(requestWithNickname("가".repeat(50)))).isZero();
        assertThat(nicknameViolationCount(requestWithNickname("가".repeat(51)))).isPositive();
    }

    private static PutMyProfileRequest requestWithNickname(String nickname) {
        return new PutMyProfileRequest(
                nickname,
                UserProfile.DepartmentType.COMPUTER_SCIENCE,
                List.of("DEVELOPMENT"),
                List.of("BACKEND_DEVELOPER"),
                UserProfile.ActivityStatus.LOOKING_FOR_TEAM,
                (short) 3,
                null,
                null,
                true,
                List.of(),
                List.of()
        );
    }

    private static int nicknameViolationCount(PutMyProfileRequest request) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            return factory.getValidator().validateProperty(request, "nickname").size();
        }
    }
}
