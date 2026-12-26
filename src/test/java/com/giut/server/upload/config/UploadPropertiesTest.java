package com.giut.server.upload.config;

import com.giut.server.upload.config.UploadCleanupProperties.Mode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import static org.assertj.core.api.Assertions.assertThat;

class UploadPropertiesTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(UploadConfig.class);

    @Test
    void startsWithoutUploadSettings() {
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(S3Presigner.class).hasSingleBean(S3Client.class);
            assertThat(context.getBean(UploadProperties.class).configured()).isFalse();
            assertThat(context.getBean(UploadCleanupProperties.class).mode()).isEqualTo(Mode.OFF);
        });
    }

    @ParameterizedTest
    @CsvSource({
            "giut-images, cdn.example.com, true",
            "giut-images, '', false",
            "giut-images, ' ', false",
            "'', cdn.example.com, false",
            "' ', cdn.example.com, false",
            "giut-images, https://cdn.example.com, false",
            "giut-images, cdn.example.com/, false"
    })
    void isConfiguredOnlyWhenBucketAndDomainArePresent(String bucket, String domain, boolean expected) {
        runner.withPropertyValues("app.upload.bucket=" + bucket, "app.upload.domain=" + domain)
                .run(context -> assertThat(context.getBean(UploadProperties.class).configured()).isEqualTo(expected));
    }

    /** 설정값으로 넣으면 테스트 도구가 끝의 공백을 잘라낼 수 있어 직접 만든다. */
    @Test
    void isNotConfiguredWhenDomainEndsWithSpace() {
        assertThat(new UploadProperties("giut-images", "cdn.example.com ").configured()).isFalse();
    }
}
