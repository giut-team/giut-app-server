package com.giut.server.upload.service;

import com.giut.server.global.alert.DiscordAlertService;
import com.giut.server.upload.config.UploadConfig;
import com.giut.server.upload.config.UploadCleanupProperties.Mode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

class UnusedImageCleanupWorkerTest {
    private final UnusedImageCleaner cleaner = mock(UnusedImageCleaner.class);
    private final DiscordAlertService discord = mock(DiscordAlertService.class);

    @ParameterizedTest
    @CsvSource({"report, REPORT", "delete, DELETE"})
    void runsInConfiguredMode(String value, Mode expected) {
        run("giut-test-images", value, () -> verify(cleaner, timeout(5_000)).clean(expected));
    }

    @ParameterizedTest
    @CsvSource({"giut-test-images, off", "giut-test-images, ''", "'', delete"})
    void doesNotRunWhenOffOrBucketIsMissing(String bucket, String value) {
        run(bucket, value, () -> verify(cleaner, after(200).never()).clean(any()));
    }

    @Test
    void alertsWhenCleanupFails() {
        RuntimeException failure = new IllegalStateException("S3 unavailable");
        doThrow(failure).when(cleaner).clean(Mode.DELETE);

        run("giut-test-images", "delete",
                () -> verify(discord, timeout(5_000)).notifyJobError("사용하지 않는 사진 정리", failure));
    }

    /** 배포 문서에 적은 환경 변수 이름으로 설정한다. */
    private void run(String bucket, String cleanupMode, Runnable verification) {
        new ApplicationContextRunner()
                .withInitializer(context -> context.getEnvironment().getPropertySources().addFirst(
                        new SystemEnvironmentPropertySource("test-systemEnvironment", Map.of(
                                "APP_UPLOAD_BUCKET", bucket,
                                "APP_UPLOAD_DOMAIN", "cdn.example.com",
                                "APP_UPLOAD_CLEANUP_MODE", cleanupMode))))
                .withUserConfiguration(UploadConfig.class)
                .withBean(UnusedImageCleaner.class, () -> cleaner)
                .withBean(DiscordAlertService.class, () -> discord)
                .withBean(UnusedImageCleanupWorker.class)
                .run(context -> {
                    context.getBean(UnusedImageCleanupWorker.class).scheduledCleanup();
                    verification.run();
                });
    }
}
