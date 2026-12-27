package com.giut.server.upload.service;

import com.giut.server.global.exception.ServiceUnavailableException;
import com.giut.server.upload.config.UploadProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImageUrlValidatorTest {

    private static final String FILE = "7c9e6679-7425-40de-944b-e07fc1f90ae7.jpg";
    private static final String UPLOADED = "https://cdn.example.com/profiles/" + FILE;

    @ParameterizedTest
    @ValueSource(strings = {
            "https://example.com/profiles/" + FILE,
            "https://cdn.example.com.evil.com/profiles/" + FILE,
            "https://evil.com/https://cdn.example.com/profiles/" + FILE,
            "http://cdn.example.com/profiles/" + FILE,
            "https://cdn.example.com/me.png",
            "https://cdn.example.com/profiles/" + FILE + "?v=1"
    })
    void acceptsOnlyUrlsMadeByUploadApi(String notUploaded) {
        ImageUrlValidator validator = new ImageUrlValidator(new UploadProperties("giut-images", "cdn.example.com"));

        assertThatCode(() -> validator.validate(UPLOADED, null)).doesNotThrowAnyException();
        assertThatIllegalArgumentException().isThrownBy(() -> validator.validate(notUploaded, null))
                .withMessage("기웃에 업로드한 사진만 등록할 수 있습니다.");
    }

    @Test
    void rejectsOnlyNewUrlsWhenUploadIsNotConfigured() {
        ImageUrlValidator validator = new ImageUrlValidator(new UploadProperties("", ""));

        assertThatThrownBy(() -> validator.validate(UPLOADED, null)).isInstanceOf(ServiceUnavailableException.class);
        assertThatCode(() -> {
            validator.validate(UPLOADED, UPLOADED);
            validator.validate(null, UPLOADED);
            validator.validate("", null);
        }).doesNotThrowAnyException();
    }
}
