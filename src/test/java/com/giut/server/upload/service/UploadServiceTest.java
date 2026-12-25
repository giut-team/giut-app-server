package com.giut.server.upload.service;

import com.giut.server.global.exception.ServiceUnavailableException;
import com.giut.server.global.exception.TooManyRequestsException;
import com.giut.server.upload.config.UploadConfig;
import com.giut.server.upload.config.UploadProperties;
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
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URI;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 가짜 AWS 키로 서명만 한다. S3에는 요청하지 않는다. */
class UploadServiceTest {

    private static final String UUID_PATTERN = "[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(UploadConfig.class, UploadRateLimiter.class, UploadService.class)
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
            PresignedUrlResponse response = service.createPresignedUrl(1L,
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
            PresignedUrlResponse response = service.createPresignedUrl(1L,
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

            assertThat(service.createPresignedUrl(1L, request).imageUrl())
                    .isNotEqualTo(service.createPresignedUrl(1L, request).imageUrl());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"image/gif", "image/svg+xml", "application/pdf", ""})
    void rejectsUnsupportedContentType(String contentType) {
        withService(service -> assertThatThrownBy(() -> service.createPresignedUrl(1L,
                new PresignedUrlRequest(Purpose.PROFILE, contentType, 812_345L)))
                .isInstanceOf(IllegalArgumentException.class));
    }

    /** AWS 키를 읽지 못하거나 업로드가 설정되지 않은 동안의 요청이 회원의 30번을 쓰면 안 된다. */
    @Test
    void countsOnlyIssuedUrls() {
        UploadRateLimiter limiter = new UploadRateLimiter();
        UploadProperties configured = new UploadProperties("giut-test-images", "cdn.example.com");
        AwsCredentialsProvider testKey = StaticCredentialsProvider.create(
                AwsBasicCredentials.create("test-access-key", "test-secret-key"));
        AwsCredentialsProvider missingKey = () -> {
            throw SdkClientException.create("Unable to load credentials");
        };
        PresignedUrlRequest request = new PresignedUrlRequest(Purpose.PROFILE, "image/jpeg", 812_345L);

        try (S3Presigner working = presigner(testKey); S3Presigner failing = presigner(missingKey)) {
            UploadService service = new UploadService(working, configured, limiter);
            UploadService unconfigured = new UploadService(working, new UploadProperties("", ""), limiter);
            UploadService withoutKey = new UploadService(failing, configured, limiter);

            for (int i = 0; i < 31; i++) {
                assertThatThrownBy(() -> unconfigured.createPresignedUrl(1L, request))
                        .isInstanceOf(ServiceUnavailableException.class);
                assertThatThrownBy(() -> withoutKey.createPresignedUrl(1L, request))
                        .isInstanceOf(SdkClientException.class);
            }
            for (int i = 0; i < 30; i++) service.createPresignedUrl(1L, request);
            assertThatThrownBy(() -> service.createPresignedUrl(1L, request))
                    .isInstanceOf(TooManyRequestsException.class);
        }
    }

    private S3Presigner presigner(AwsCredentialsProvider credentials) {
        return S3Presigner.builder().region(Region.AP_NORTHEAST_2).credentialsProvider(credentials).build();
    }

    private void withService(Consumer<UploadService> assertion) {
        runner.run(context -> assertion.accept(context.getBean(UploadService.class)));
    }
}
