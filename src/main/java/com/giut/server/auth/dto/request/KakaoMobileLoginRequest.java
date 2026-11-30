package com.giut.server.auth.dto.request;

import jakarta.validation.constraints.NotBlank;

public record KakaoMobileLoginRequest(@NotBlank String kakaoAccessToken) {
}
