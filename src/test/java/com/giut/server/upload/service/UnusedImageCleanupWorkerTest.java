package com.giut.server.upload.service;

import com.giut.server.upload.config.UploadConfig;
import com.giut.server.upload.config.UploadCleanupProperties.Mode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

class UnusedImageCleanupWorkerTest {
    private final UnusedImageCleaner cleaner = mock(UnusedImageCleaner.class);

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
                .withBean(UnusedImageCleanupWorker.class)
                .run(context -> {
                    context.getBean(UnusedImageCleanupWorker.class).scheduledCleanup();
                    verification.run();
                });
    }
}
