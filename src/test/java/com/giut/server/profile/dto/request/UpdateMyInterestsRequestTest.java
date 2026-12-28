package com.giut.server.profile.dto.request;

import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class UpdateMyInterestsRequestTest {

    @Test
    void acceptsZeroToThreeInterestsOnly() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();

            assertThat(validator.validate(new UpdateMyInterestsRequest(List.of()))).isEmpty();
            assertThat(validator.validate(new UpdateMyInterestsRequest(List.of(1L, 2L, 3L)))).isEmpty();
            assertThat(validator.validate(new UpdateMyInterestsRequest(List.of(1L, 2L, 3L, 4L))))
                    .extracting("message")
                    .containsExactly("관심 분야는 최대 3개까지 선택할 수 있습니다.");
            assertThat(validator.validate(new UpdateMyInterestsRequest(null))).hasSize(1);
        }
    }
}
