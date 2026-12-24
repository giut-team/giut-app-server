package com.giut.server.upload.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record PresignedUrlRequest(
        @Schema(description = "이미지를 저장할 곳", example = "PROFILE")
        @NotNull(message = "이미지 용도는 필수입니다.")
        Purpose purpose,

        @Schema(description = "올릴 파일의 Content-Type", example = "image/jpeg", allowableValues = {"image/jpeg", "image/png", "image/webp"})
        @NotNull(message = "이미지 형식은 필수입니다.")
        String contentType,

        @Schema(description = "압축한 뒤의 파일 크기(바이트). 최대 5MB", example = "812345")
        @NotNull(message = "파일 크기는 필수입니다.")
        @Min(value = 1, message = "파일 크기는 1바이트 이상이어야 합니다.")
        @Max(value = MAX_FILE_SIZE, message = "이미지는 5MB 이하여야 합니다.")
        Long fileSize
) {
    public static final long MAX_FILE_SIZE = 5 * 1024 * 1024;

    public enum Purpose {
        PROFILE,
        PORTFOLIO
    }
}
