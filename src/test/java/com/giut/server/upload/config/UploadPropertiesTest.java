package com.giut.server.upload.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import static org.assertj.core.api.Assertions.assertThat;

class UploadPropertiesTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(UploadConfig.class);

    @Test
    void startsWithoutUploadSettings() {
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(S3Presigner.class);
            assertThat(context.getBean(UploadProperties.class).configured()).isFalse();
        });
    }

    @ParameterizedTest
    @CsvSource({
            "giut-images, cdn.example.com, true",
            "giut-images, '', false",
            "giut-images, ' ', false",
            "'', cdn.example.com, false",
            "' ', cdn.example.com, false"
    })
    void isConfiguredOnlyWhenBucketAndDomainArePresent(String bucket, String domain, boolean expected) {
        runner.withPropertyValues("app.upload.bucket=" + bucket, "app.upload.domain=" + domain)
                .run(context -> assertThat(context.getBean(UploadProperties.class).configured()).isEqualTo(expected));
    }
}
