package com.giut.server.upload.service;

import com.giut.server.upload.config.UploadCleanupProperties.Mode;
import com.giut.server.upload.config.UploadProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UnusedImageCleanerTest {

    private static final String BUCKET = "giut-test-images";
    private static final Instant NOW = Instant.parse("2026-12-26T19:00:00Z");
    private static final Instant ONE_DAY_AGO = NOW.minus(Duration.ofDays(1));

    private final FakeS3 s3 = new FakeS3();
    private final Set<String> usedImages = new HashSet<>();
    private final UsedImageReader usedImageReader = mock(UsedImageReader.class);
    private final UnusedImageCleaner cleaner = new UnusedImageCleaner(
            s3, new UploadProperties(BUCKET, "cdn.example.com"), usedImageReader, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void setUp() {
        when(usedImageReader.readKeys()).thenAnswer(invocation -> Set.copyOf(usedImages));
    }

    @Test
    void deletesOnlyUnusedServerNamedImagesUploadedAtLeastOneDayAgo() {
        upload("profiles", "jpg", ONE_DAY_AGO);
        upload("portfolio", "webp", ONE_DAY_AGO.minus(Duration.ofDays(90)));

        String recent = upload("profiles", "png", ONE_DAY_AGO.plusNanos(1));
        String used = upload("portfolio", "png", ONE_DAY_AGO);
        usedImages.add(used);
        List<String> otherNames = List.of(
                "profiles/",
                "profiles/default.png",
                "profiles/" + UUID.randomUUID() + ".gif",
                "portfolio/" + UUID.randomUUID() + ".jpg.bak",
                "portfolio/backup/" + UUID.randomUUID() + ".jpg",
                "portfolio/backup/profiles/" + UUID.randomUUID() + ".jpg",
                "competitions/" + UUID.randomUUID() + ".jpg");
        otherNames.forEach(key -> s3.objects.put(key, ONE_DAY_AGO));

        cleaner.clean(Mode.DELETE);

        assertThat(s3.objects.keySet()).contains(recent, used).containsAll(otherNames)
                .hasSize(otherNames.size() + 2);
    }

    @Test
    void readsEveryPageBeforeReadingUsedImages() {
        for (int i = 0; i < 2_001; i++) {
            upload("profiles", "jpg", ONE_DAY_AGO);
            upload("portfolio", "jpg", ONE_DAY_AGO);
        }
        // S3 목록을 읽는 동안 사용자가 저장한 사진이다. DB를 먼저 읽으면 지워진다.
        String savedWhileListing = upload("profiles", "jpg", ONE_DAY_AGO);
        s3.onList = () -> usedImages.add(savedWhileListing);

        cleaner.clean(Mode.DELETE);

        assertThat(s3.objects.keySet()).containsExactly(savedWhileListing);
    }

    @Test
    void deletesNothingWhenReadingFails() {
        for (int i = 0; i < 1_001; i++) {
            upload("portfolio", "jpg", ONE_DAY_AGO);
        }
        s3.failOnNextPage = true;
        assertThatThrownBy(() -> cleaner.clean(Mode.DELETE)).isInstanceOf(SdkClientException.class);
        assertThat(s3.deleteRequests).isEmpty();

        s3.failOnNextPage = false;
        when(usedImageReader.readKeys()).thenThrow(new IllegalStateException("DB failure"));
        assertThatThrownBy(() -> cleaner.clean(Mode.DELETE)).hasMessage("DB failure");
        assertThat(s3.deleteRequests).isEmpty();
    }

    @Test
    void reportSendsNoDeleteRequest() {
        upload("profiles", "jpg", ONE_DAY_AGO);

        cleaner.clean(Mode.REPORT);

        assertThat(s3.deleteRequests).isEmpty();
    }

    @Test
    void failedDeletionDoesNotStopOthersAndIsRetriedOnNextRun() {
        for (int i = 0; i < 3; i++) {
            upload("profiles", "jpg", ONE_DAY_AGO);
        }
        // S3는 이름순으로 돌려주므로 맨 앞 사진이 실패해도 뒤의 사진이 지워지는지 확인한다.
        String failing = s3.objects.keySet().iterator().next();
        s3.failingKeys.add(failing);

        cleaner.clean(Mode.DELETE);
        assertThat(s3.objects.keySet()).containsExactly(failing);

        s3.failingKeys.clear();
        cleaner.clean(Mode.DELETE);
        assertThat(s3.objects).isEmpty();
    }

    private String upload(String directory, String extension, Instant uploadedAt) {
        String key = directory + "/" + UUID.randomUUID() + "." + extension;
        s3.objects.put(key, uploadedAt);
        return key;
    }

    /** 실제 S3처럼 이름순으로 한 번에 1,000개까지만 돌려준다. */
    private static class FakeS3 implements S3Client {
        private final TreeMap<String, Instant> objects = new TreeMap<>();
        private final List<String> deleteRequests = new ArrayList<>();
        private final Set<String> failingKeys = new HashSet<>();
        private boolean failOnNextPage;
        private Runnable onList = () -> { };

        @Override
        public ListObjectsV2Response listObjectsV2(ListObjectsV2Request request) {
            assertThat(request.bucket()).isEqualTo(BUCKET);
            String lastKey = request.continuationToken();
            if (failOnNextPage && lastKey != null) {
                throw SdkClientException.create("S3 list failure");
            }
            onList.run();
            List<S3Object> remaining = (lastKey == null ? objects : objects.tailMap(lastKey, false)).entrySet().stream()
                    .filter(entry -> entry.getKey().startsWith(request.prefix()))
                    .map(this::toS3Object)
                    .toList();
            List<S3Object> page = remaining.subList(0, Math.min(1_000, remaining.size()));
            boolean truncated = remaining.size() > page.size();
            return ListObjectsV2Response.builder()
                    .contents(page)
                    .isTruncated(truncated)
                    .nextContinuationToken(truncated ? page.getLast().key() : null)
                    .build();
        }

        @Override
        public DeleteObjectResponse deleteObject(DeleteObjectRequest request) {
            assertThat(request.bucket()).isEqualTo(BUCKET);
            deleteRequests.add(request.key());
            if (failingKeys.contains(request.key())) {
                throw SdkClientException.create("S3 delete failure");
            }
            objects.remove(request.key());
            return DeleteObjectResponse.builder().build();
        }

        private S3Object toS3Object(Map.Entry<String, Instant> entry) {
            return S3Object.builder().key(entry.getKey()).lastModified(entry.getValue()).build();
        }

        @Override
        public String serviceName() {
            return SERVICE_NAME;
        }

        @Override
        public void close() {
        }
    }
}
