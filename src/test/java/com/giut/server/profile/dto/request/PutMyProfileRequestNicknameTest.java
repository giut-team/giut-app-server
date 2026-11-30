package com.giut.server.profile.dto.request;

import com.giut.server.profile.entity.UserProfile;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PutMyProfileRequestNicknameTest {

    @Test
    void stripsNicknameBeforeValidation() {
        var request = requestWithNickname("\n 홍길동\u3000");

        assertThat(request.nickname()).isEqualTo("홍길동");
        assertThat(nicknameViolationCount(request)).isZero();
    }

    @Test
    void acceptsOmittedNickname() {
        assertThat(nicknameViolationCount(requestWithNickname(null))).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\u3000", "\t\n"})
    void rejectsNicknameThatIsEmptyAfterStripping(String nickname) {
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
