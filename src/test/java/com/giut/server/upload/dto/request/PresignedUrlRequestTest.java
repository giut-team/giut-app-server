package com.giut.server.upload.dto.request;

import com.giut.server.upload.dto.request.PresignedUrlRequest.Purpose;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PresignedUrlRequestTest {

    @ParameterizedTest
    @ValueSource(longs = {1, 5_242_880})
    void acceptsFileSizeUpToFiveMegabytes(Long fileSize) {
        assertThat(invalidFields(new PresignedUrlRequest(Purpose.PROFILE, "image/jpeg", fileSize))).isEmpty();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {0, 5_242_881})
    void rejectsMissingOrOutOfRangeFileSize(Long fileSize) {
        assertThat(invalidFields(new PresignedUrlRequest(Purpose.PROFILE, "image/jpeg", fileSize)))
                .containsExactly("fileSize");
    }

    @Test
    void requiresPurposeAndContentType() {
        assertThat(invalidFields(new PresignedUrlRequest(null, null, 1L)))
                .containsExactlyInAnyOrder("purpose", "contentType");
    }

    private static List<String> invalidFields(PresignedUrlRequest request) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            return factory.getValidator().validate(request).stream()
                    .map(violation -> violation.getPropertyPath().toString())
                    .toList();
        }
    }
}
