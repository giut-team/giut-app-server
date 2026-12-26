package com.giut.server.upload.service;

import com.giut.server.global.exception.ServiceUnavailableException;
import com.giut.server.upload.config.UploadProperties;
import com.giut.server.upload.dto.request.PresignedUrlRequest;
import com.giut.server.upload.dto.response.PresignedUrlResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class UploadService {

    private static final Duration URL_TTL = Duration.ofMinutes(5);
    private static final Map<String, String> EXTENSIONS = Map.of(
            "image/jpeg", "jpg",
            "image/png", "png",
            "image/webp", "webp"
    );

    private final S3Presigner s3Presigner;
    private final UploadProperties properties;
    private final UploadRateLimiter rateLimiter;

    public PresignedUrlResponse createPresignedUrl(Long memberId, PresignedUrlRequest request) {
        if (!properties.configured()) {
            throw new ServiceUnavailableException("이미지 업로드가 설정되지 않았습니다.");
        }
        String extension = EXTENSIONS.get(request.contentType());
        if (extension == null) {
            throw new IllegalArgumentException("JPEG, PNG, WebP 이미지만 올릴 수 있습니다.");
        }
        // 공유 프로필은 회원 ID를 숨긴다. 이미지 주소로 드러나지 않게 경로에 회원 ID를 넣지 않는다.
        String key = directory(request.purpose()) + "/" + UUID.randomUUID() + "." + extension;

        // 형식과 크기를 서명에 넣으면 S3가 요청과 다른 파일을 거절한다.
        String uploadUrl = s3Presigner.presignPutObject(presign -> presign
                .signatureDuration(URL_TTL)
                .putObjectRequest(object -> object
                        .bucket(properties.bucket())
                        .key(key)
                        .contentType(request.contentType())
                        .contentLength(request.fileSize()))
        ).url().toString();
        // 서명에 실패한 요청은 세지 않도록 URL을 만든 뒤에 센다. 한도를 넘으면 이 URL은 돌려주지 않는다.
        rateLimiter.acquire(memberId);

        return new PresignedUrlResponse(uploadUrl, "https://" + properties.domain() + "/" + key, URL_TTL.toSeconds());
    }

    private String directory(PresignedUrlRequest.Purpose purpose) {
        return switch (purpose) {
            case PROFILE -> "profiles";
            case PORTFOLIO -> "portfolio";
        };
    }
}
