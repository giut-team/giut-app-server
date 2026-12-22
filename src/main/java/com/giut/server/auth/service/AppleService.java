package com.giut.server.auth.service;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.giut.server.auth.dto.response.LoginResponse;
import com.giut.server.auth.exception.AuthenticationFailedException;
import com.giut.server.global.exception.ConflictException;
import com.giut.server.auth.exception.AppleApiException;
import com.giut.server.auth.security.AppleJwtValidator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class AppleService {

    private static final String APPLE_AUTHORIZATION_URL = "https://appleid.apple.com/auth/authorize";

    private final AppleJwtValidator appleJwtValidator;
    private final AppleTokenClient appleTokenClient;
    private final AppleAccountService appleAccountService;

    @Value("${apple.client-id}")
    private String appleClientId;

    @Value("${apple.redirect-uri}")
    private String appleRedirectUri;

    public String getAuthorizationUrl(String state, String nonce) {
        return UriComponentsBuilder
                .fromUriString(APPLE_AUTHORIZATION_URL)
                .queryParam("client_id", appleClientId)
                .queryParam("redirect_uri", appleRedirectUri)
                .queryParam("response_type", "code id_token")
                .queryParam("response_mode", "form_post")
                .queryParam("scope", "name email")
                .queryParam("state", state)
                .queryParam("nonce", nonce)
                .encode()
                .build()
                .toUriString();
    }

    /** Apple 호출 동안 DB 커넥션을 잡지 않도록 트랜잭션은 회원 처리({@link AppleAccountService})에서만 연다. */
    public LoginResponse loginWithApple(String authorizationCode, String identityToken, String fullName, String expectedNonce) {
        try {
            // 프런트가 전달한 콜백 identity token은 nonce로 재전송 공격을 막을 수 있지만 위조된 값일 수 있다.
            // authorizationCode를 Apple 서버와 직접 교환해 받은 두 번째 identity token은 nonce는 없지만
            // 신뢰할 수 있는 채널에서 왔으므로, 두 토큰의 sub(Apple 사용자 ID)가 같은지 교차 검증한다.
            Map<String, Object> callbackClaims = appleJwtValidator.validateAndGetClaims(identityToken, appleClientId, expectedNonce);
            AppleTokenClient.AppleTokenResponse tokenResponse = appleTokenClient.exchangeAuthorizationCode(
                    authorizationCode, appleClientId, appleRedirectUri);
            Map<String, Object> claims = appleJwtValidator.validateAndGetClaims(tokenResponse.identityToken(), appleClientId);

            String callbackAppleUserId = appleJwtValidator.extractAppleUserId(callbackClaims);
            String appleUserId = appleJwtValidator.extractAppleUserId(claims);
            if (!callbackAppleUserId.equals(appleUserId)) {
                throw new AuthenticationFailedException("Apple 사용자 정보가 일치하지 않습니다.");
            }

            String email = appleJwtValidator.extractEmail(claims);
            return appleAccountService.login(appleUserId, email, fullName);
        } catch (AuthenticationFailedException | ConflictException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            throw new AuthenticationFailedException("유효하지 않은 Apple identity token입니다.");
        } catch (Exception e) {
            log.error("Apple login failed", e);
            throw new AppleApiException(HttpStatus.BAD_GATEWAY, "Apple 로그인 처리에 실패했습니다.");
        }
    }

    public String extractFullName(String userJson) {
        if (userJson == null || userJson.isBlank()) {
            return null;
        }

        try {
            JsonObject user = JsonParser.parseString(userJson).getAsJsonObject();
            if (!user.has("name") || !user.get("name").isJsonObject()) {
                return null;
            }

            JsonObject name = user.getAsJsonObject("name");
            String firstName = name.has("firstName") && !name.get("firstName").isJsonNull()
                    ? name.get("firstName").getAsString().trim()
                    : "";
            String lastName = name.has("lastName") && !name.get("lastName").isJsonNull()
                    ? name.get("lastName").getAsString().trim()
                    : "";
            String fullName = (lastName + firstName).trim();
            return fullName.isBlank() ? null : fullName;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Apple 사용자 이름 형식이 올바르지 않습니다.");
        }
    }
}
