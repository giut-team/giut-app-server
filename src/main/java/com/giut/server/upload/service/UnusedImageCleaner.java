package com.giut.server.upload.service;

import com.giut.server.upload.config.UploadCleanupProperties.Mode;
import com.giut.server.upload.config.UploadProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 올린 지 하루가 지났고 DB 어디에도 주소가 없는 사진을 찾아 로그에 남긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class UnusedImageCleaner {

    /** 업로드한 뒤 저장하기 전인 사진을 지우지 않기 위한 여유. */
    private static final Duration GRACE_PERIOD = Duration.ofDays(1);

    private final S3Client s3Client;
    private final UploadProperties properties;
    private final UsedImageReader usedImageReader;
    private final Clock clock;

    void clean(Mode mode) {
        // S3를 먼저 읽는다. DB를 먼저 읽으면 그 뒤에 저장한 사진을 쓰지 않는 사진으로 본다.
        List<String> oldImages = findOldImages(clock.instant().minus(GRACE_PERIOD));
        Set<String> usedImages = usedImageReader.readKeys();
        List<String> unusedImages = oldImages.stream().filter(key -> !usedImages.contains(key)).toList();
        log.info("Unused image cleanup started. mode={}, oldImages={}, usedImages={}, unusedImages={}",
                mode, oldImages.size(), usedImages.size(), unusedImages.size());

        for (String key : unusedImages) {
            log.info("Unused image found. key={}", key);
        }
    }

    private List<String> findOldImages(Instant uploadedBefore) {
        return Stream.of("profiles/", "portfolio/")
                .flatMap(prefix -> s3Client.listObjectsV2Paginator(
                        list -> list.bucket(properties.bucket()).prefix(prefix)).contents().stream())
                .filter(image -> !image.lastModified().isAfter(uploadedBefore))
                .map(S3Object::key)
                .filter(key -> UsedImageReader.IMAGE_KEY.matcher(key).matches())
                .toList();
    }
}
