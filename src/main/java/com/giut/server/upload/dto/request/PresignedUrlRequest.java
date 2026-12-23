package com.giut.server.upload.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record PresignedUrlRequest(
        @NotNull(message = "이미지 용도는 필수입니다.")
        Purpose purpose,

        @NotNull(message = "이미지 형식은 필수입니다.")
        String contentType,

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
