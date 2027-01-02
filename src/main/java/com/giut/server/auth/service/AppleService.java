package com.giut.server.auth.service;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.giut.server.auth.dto.response.LoginResponse;
import com.giut.server.auth.exception.AuthenticationFailedException;
import com.giut.server.auth.exception.AppleApiException;
import com.giut.server.auth.security.AppleJwtValidator;
import com.giut.server.global.alert.RequestSteps;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.ParseException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;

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

    @Value("${apple.mobile-client-id:com.giut.app}")
    private String appleMobileClientId;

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

    public LoginResponse loginWithApple(String authorizationCode, String identityToken, String fullName, String expectedNonce) {
        return login(authorizationCode, identityToken, fullName, expectedNonce, appleClientId, appleRedirectUri);
    }

    /** 앱은 Apple에 원본 nonce의 SHA-256(소문자 hex)을 넘기므로, 토큰의 nonce를 같은 방식으로 해시한 값과 비교한다. */
    public LoginResponse loginWithAppleMobile(
            String authorizationCode, String identityToken, String givenName, String familyName, String rawNonce) {
        return login(authorizationCode, identityToken, joinName(familyName, givenName), sha256Hex(rawNonce),
                appleMobileClientId, null);
    }

    /** Apple 호출 동안 DB 커넥션을 잡지 않도록 트랜잭션은 회원 처리({@link AppleAccountService})에서만 연다. */
    private LoginResponse login(String authorizationCode, String identityToken, String fullName, String expectedNonce,
                                String clientId, String redirectUri) {
        try {
            // 프런트가 전달한 콜백 identity token은 nonce로 재전송 공격을 막을 수 있지만 위조된 값일 수 있다.
            // authorizationCode를 Apple 서버와 직접 교환해 받은 두 번째 identity token은 nonce는 없지만
            // 신뢰할 수 있는 채널에서 왔으므로, 두 토큰의 sub(Apple 사용자 ID)가 같은지 교차 검증한다.
            Map<String, Object> callbackClaims = RequestSteps.measure("ID 토큰 확인",
                    () -> appleJwtValidator.validateAndGetClaims(identityToken, clientId, expectedNonce));
            AppleTokenClient.AppleTokenResponse tokenResponse = RequestSteps.measure("토큰 교환",
                    () -> appleTokenClient.exchangeAuthorizationCode(authorizationCode, clientId, redirectUri));
            Map<String, Object> claims = RequestSteps.measure("교환한 토큰 확인",
                    () -> appleJwtValidator.validateAndGetClaims(tokenResponse.identityToken(), clientId));

            String callbackAppleUserId = appleJwtValidator.extractAppleUserId(callbackClaims);
            String appleUserId = appleJwtValidator.extractAppleUserId(claims);
            if (!callbackAppleUserId.equals(appleUserId)) {
                throw new AuthenticationFailedException("Apple 사용자 정보가 일치하지 않습니다.");
            }

            String email = appleJwtValidator.extractEmail(claims);
            return RequestSteps.measure("회원 처리",
                    () -> LoginConflictRetry.login("Apple", () -> appleAccountService.login(
                            appleUserId, email, fullName, clientId, tokenResponse.refreshToken())));
        } catch (AuthenticationFailedException e) {
            throw e;
        } catch (IllegalArgumentException | ParseException e) {
            log.info("Apple identity token rejected. reason={}", e.getMessage());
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
                    ? name.get("firstName").getAsString()
                    : null;
            String lastName = name.has("lastName") && !name.get("lastName").isJsonNull()
                    ? name.get("lastName").getAsString()
                    : null;
            return joinName(lastName, firstName);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Apple 사용자 이름 형식이 올바르지 않습니다.");
        }
    }

    private String joinName(String familyName, String givenName) {
        String fullName = Objects.toString(familyName, "").trim() + Objects.toString(givenName, "").trim();
        return fullName.isBlank() ? null : fullName;
    }

    private String sha256Hex(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", e);
        }
    }
}
