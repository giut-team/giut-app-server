package com.giut.server.auth.dto.response;

public record RefreshTokenResponse(String accessToken, String refreshToken, String tokenType) {
}
