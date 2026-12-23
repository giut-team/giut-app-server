package com.giut.server.auth.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

public record AppleMobileLoginRequest(
        @NotBlank String identityToken,
        @NotBlank String authorizationCode,
        @Schema(description = "앱이 만든 원본 nonce. Apple에는 이 값의 SHA-256을 소문자 hex로 넘긴다.")
        @NotBlank String nonce,
        @Schema(description = "Apple이 최초 로그인에서만 주는 이름")
        String givenName,
        @Schema(description = "Apple이 최초 로그인에서만 주는 성")
        String familyName
) {
}
