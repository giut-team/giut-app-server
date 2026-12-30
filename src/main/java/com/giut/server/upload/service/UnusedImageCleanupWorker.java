package com.giut.server.upload.service;

import com.giut.server.global.alert.DiscordAlertService;
import com.giut.server.upload.config.UploadCleanupProperties;
import com.giut.server.upload.config.UploadCleanupProperties.Mode;
import com.giut.server.upload.config.UploadProperties;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 매일 새벽 사용하지 않는 사진을 정리한다. S3 응답을 기다리느라 다른 예약 작업을 막지 않도록 전용 스레드에서 실행한다. */
@Slf4j
@Component
class UnusedImageCleanupWorker {

    private final UnusedImageCleaner cleaner;
    private final DiscordAlertService discordAlertService;
    private final Mode mode;
    private final boolean enabled;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "unused-image-cleanup");
        thread.setDaemon(true);
        return thread;
    });

    UnusedImageCleanupWorker(UnusedImageCleaner cleaner, UploadProperties uploadProperties,
                             UploadCleanupProperties cleanupProperties, DiscordAlertService discordAlertService) {
        this.cleaner = cleaner;
        this.discordAlertService = discordAlertService;
        this.mode = cleanupProperties.mode();
        this.enabled = mode != Mode.OFF && uploadProperties.configured();
    }

    @Scheduled(cron = "0 0 4 * * *", zone = "Asia/Seoul")
    void scheduledCleanup() {
        if (!enabled) {
            return;
        }
        executor.execute(() -> {
            try {
                cleaner.clean(mode);
            } catch (RuntimeException e) {
                log.warn("Unused image cleanup failed. It will run again tomorrow.", e);
                discordAlertService.notifyJobError("사용하지 않는 사진 정리", e);
            }
        });
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
