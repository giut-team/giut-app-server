package com.giut.server.upload.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

public record PresignedUrlResponse(
        @Schema(description = "S3에 PUT으로 파일을 올릴 주소. 저장하지 않습니다.")
        String uploadUrl,
        @Schema(description = "저장하고 화면에 보여줄 이미지 주소", example = "https://cdn.giut.store/profiles/3f2b8c1e-5a4d-4e6f-9b7a-1c2d3e4f5a6b.jpg")
        String imageUrl,
        @Schema(description = "uploadUrl 유효 시간(초)", example = "300")
        long expiresInSeconds
) {
}
