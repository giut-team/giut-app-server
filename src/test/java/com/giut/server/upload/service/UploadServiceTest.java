package com.giut.server.upload.service;

import com.giut.server.upload.config.UploadConfig;
import com.giut.server.upload.dto.request.PresignedUrlRequest;
import com.giut.server.upload.dto.request.PresignedUrlRequest.Purpose;
import com.giut.server.upload.dto.response.PresignedUrlResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 가짜 AWS 키로 서명만 한다. S3에는 요청하지 않는다. */
class UploadServiceTest {

    private static final String UUID_PATTERN = "[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(UploadConfig.class, UploadService.class)
            .withPropertyValues("app.upload.bucket=giut-test-images", "app.upload.domain=cdn.example.com")
            .withSystemProperties("aws.accessKeyId=test-access-key", "aws.secretAccessKey=test-secret-key");

    @ParameterizedTest
    @CsvSource({
            "PROFILE, image/jpeg, profiles, jpg",
            "PROFILE, image/png, profiles, png",
            "PORTFOLIO, image/webp, portfolio, webp"
    })
    void createsMatchingUploadAndImageUrls(Purpose purpose, String contentType, String directory, String extension) {
        withService(service -> {
            PresignedUrlResponse response = service.createPresignedUrl(
                    new PresignedUrlRequest(purpose, contentType, 812_345L));
            URI uploadUrl = URI.create(response.uploadUrl());

            assertThat(uploadUrl.getHost()).isEqualTo("giut-test-images.s3.ap-northeast-2.amazonaws.com");
            assertThat(uploadUrl.getPath()).matches("/" + directory + "/" + UUID_PATTERN + "\\." + extension);
            assertThat(response.imageUrl()).isEqualTo("https://cdn.example.com" + uploadUrl.getPath());
        });
    }

    /** 크기와 형식이 서명에서 빠지면 S3가 요청과 다른 파일도 받는다. 다른 헤더가 늘면 앱의 업로드가 거절된다. */
    @Test
    void signsSizeAndTypeForFiveMinutes() {
        withService(service -> {
            PresignedUrlResponse response = service.createPresignedUrl(
                    new PresignedUrlRequest(Purpose.PROFILE, "image/jpeg", 812_345L));
            UriComponents uploadUrl = UriComponentsBuilder.fromUri(URI.create(response.uploadUrl())).build();

            assertThat(uploadUrl.getQueryParams().getFirst("X-Amz-SignedHeaders").split("%3B"))
                    .containsExactlyInAnyOrder("content-length", "content-type", "host");
            assertThat(uploadUrl.getQueryParams().getFirst("X-Amz-Expires")).isEqualTo("300");
            assertThat(response.expiresInSeconds()).isEqualTo(300);
        });
    }

    @Test
    void createsDifferentFileNameForSameRequest() {
        withService(service -> {
            PresignedUrlRequest request = new PresignedUrlRequest(Purpose.PROFILE, "image/jpeg", 812_345L);

            assertThat(service.createPresignedUrl(request).imageUrl())
                    .isNotEqualTo(service.createPresignedUrl(request).imageUrl());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"image/gif", "image/svg+xml", "application/pdf", ""})
    void rejectsUnsupportedContentType(String contentType) {
        withService(service -> assertThatThrownBy(() -> service.createPresignedUrl(
                new PresignedUrlRequest(Purpose.PROFILE, contentType, 812_345L)))
                .isInstanceOf(IllegalArgumentException.class));
    }

    private void withService(Consumer<UploadService> assertion) {
        runner.run(context -> assertion.accept(context.getBean(UploadService.class)));
    }
}
