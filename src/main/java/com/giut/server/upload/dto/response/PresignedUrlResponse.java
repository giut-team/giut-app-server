package com.giut.server.upload.dto.response;

public record PresignedUrlResponse(
        String uploadUrl,
        String imageUrl,
        long expiresInSeconds
) {
}
