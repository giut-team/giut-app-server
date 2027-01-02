package com.giut.server.auth.service;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.giut.server.auth.dto.response.LoginResponse;
import com.giut.server.auth.exception.AuthenticationFailedException;
import com.giut.server.auth.exception.KakaoApiException;
import com.giut.server.global.alert.RequestSteps;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Duration;

@Service
@Slf4j
@RequiredArgsConstructor
public class KakaoService {

    private static final String KAKAO_AUTHORIZATION_URL = "https://kauth.kakao.com/oauth/authorize";
    private static final String KAKAO_TOKEN_URL = "https://kauth.kakao.com/oauth/token";
    private static final String KAKAO_TOKEN_INFO_URL = "https://kapi.kakao.com/v1/user/access_token_info";
    private static final String KAKAO_USER_INFO_URL = "https://kapi.kakao.com/v2/user/me";
    private static final String KAKAO_UNLINK_URL = "https://kapi.kakao.com/v1/user/unlink";
    private static final String KAKAO_NOT_LINKED_CODE = "-101";
    private static final Duration KAKAO_REQUEST_TIMEOUT = Duration.ofSeconds(5);

    private final KakaoAccountService kakaoAccountService;
    private final WebClient webClient;

    @Value("${kakao.rest-api-key}")
    private String restApiKey;

    @Value("${kakao.redirect-uri}")
    private String redirectUri;

    @Value("${kakao.client-secret:}")
    private String clientSecret;

    @Value("${kakao.app-id:0}")
    private long appId;

    @Value("${kakao.admin-key:}")
    private String adminKey;

    public String getAuthorizationUrl(String state) {
        return UriComponentsBuilder
                .fromUriString(KAKAO_AUTHORIZATION_URL)
                .queryParam("client_id", restApiKey)
                .queryParam("redirect_uri", redirectUri)
                .queryParam("response_type", "code")
                .queryParam("state", state)
                .build()
                .toUriString();
    }

    /** 카카오 호출 동안 DB 커넥션을 잡지 않도록 트랜잭션은 회원 처리({@link KakaoAccountService})에서만 연다. */
    public LoginResponse login(String authorizationCode) {
        String kakaoAccessToken = getAccessToken(authorizationCode);
        return loginMember(getUserInfo(kakaoAccessToken, false));
    }

    /** 모바일 SDK가 받은 카카오 토큰이 우리 앱에서 발급된 것인지 확인한 뒤 로그인한다. */
    public LoginResponse loginWithAccessToken(String kakaoAccessToken) {
        if (appId <= 0) {
            throw new KakaoApiException(HttpStatus.SERVICE_UNAVAILABLE, "모바일 카카오 로그인이 설정되지 않았습니다.");
        }

        String failureMessage = "카카오 액세스 토큰 정보 조회에 실패했습니다.";
        JsonObject tokenInfo = requestJson("토큰 확인", webClient.get().uri(KAKAO_TOKEN_INFO_URL)
                .headers(headers -> headers.setBearerAuth(kakaoAccessToken)), failureMessage, true);
        if (requiredLong(tokenInfo, "app_id", failureMessage) != appId
                || requiredLong(tokenInfo, "expires_in", failureMessage) <= 0) {
            throw new AuthenticationFailedException("유효하지 않은 카카오 액세스 토큰입니다.");
        }

        String providerId = requiredString(tokenInfo, "id", failureMessage);
        KakaoUserInfo userInfo = getUserInfo(kakaoAccessToken, true);
        if (!providerId.equals(userInfo.providerId())) {
            throw new KakaoApiException(HttpStatus.BAD_GATEWAY, "카카오 사용자 정보가 일치하지 않습니다.");
        }
        return loginMember(userInfo);
    }

    /** 회원의 카카오 계정과 기웃의 연결을 끊는다. 이미 끊긴 회원이면 그대로 끝낸다. */
    public void unlink(String providerId) {
        if (adminKey.isBlank()) {
            throw new IllegalStateException("kakao.admin-key를 설정하세요.");
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("target_id_type", "user_id");
        form.add("target_id", providerId);

        try {
            webClient.post().uri(KAKAO_UNLINK_URL)
                    .header(HttpHeaders.AUTHORIZATION, "KakaoAK " + adminKey)
                    .body(BodyInserters.fromFormData(form))
                    .retrieve().toBodilessEntity().block(KAKAO_REQUEST_TIMEOUT);
        } catch (WebClientResponseException e) {
            String code = errorCode(e);
            if (KAKAO_NOT_LINKED_CODE.equals(code)) {
                return;
            }
            // 카카오가 오류 문구에 앱 키를 넣기도 하므로 응답 본문은 남기지 않는다.
            log.warn("Kakao unlink failed. status={}, code={}", e.getStatusCode().value(), code);
            throw new KakaoApiException(HttpStatus.BAD_GATEWAY, "카카오 연결 해제에 실패했습니다.");
        } catch (RuntimeException e) {
            log.warn("Kakao unlink failed. reason={}", e.getMessage());
            throw new KakaoApiException(HttpStatus.BAD_GATEWAY, "카카오 연결 해제에 실패했습니다.");
        }
    }

    private LoginResponse loginMember(KakaoUserInfo userInfo) {
        return RequestSteps.measure("회원 처리",
                () -> LoginConflictRetry.login("Kakao", () -> kakaoAccountService.login(userInfo)));
    }

    private String getAccessToken(String authorizationCode) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", restApiKey);
        form.add("redirect_uri", redirectUri);
        form.add("code", authorizationCode);
        if (clientSecret != null && !clientSecret.isBlank()) {
            form.add("client_secret", clientSecret);
        }

        JsonObject tokenResponse = requestJson("토큰 발급", webClient.post().uri(KAKAO_TOKEN_URL)
                .body(BodyInserters.fromFormData(form)), "카카오 토큰 발급에 실패했습니다.", false);
        return requiredString(tokenResponse, "access_token", "카카오 액세스 토큰이 없습니다.");
    }

    private KakaoUserInfo getUserInfo(String accessToken, boolean validateClientToken) {
        JsonObject response = requestJson("사용자 정보", webClient.get().uri(KAKAO_USER_INFO_URL)
                .headers(headers -> headers.setBearerAuth(accessToken)),
                "카카오 사용자 정보 조회에 실패했습니다.", validateClientToken);
        String providerId = requiredString(response, "id", "카카오 사용자 식별자가 없습니다.");

        JsonObject properties = response.has("properties") && response.get("properties").isJsonObject()
                ? response.getAsJsonObject("properties")
                : new JsonObject();
        String nickname = optionalString(properties, "nickname", "기웃 사용자");

        JsonObject kakaoAccount = response.has("kakao_account") && response.get("kakao_account").isJsonObject()
                ? response.getAsJsonObject("kakao_account")
                : new JsonObject();
        String email = optionalString(kakaoAccount, "email", null);
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("카카오 이메일 제공 동의가 필요합니다.");
        }

        return new KakaoUserInfo(providerId, email, nickname);
    }

    /** validateClientToken이면 앱이 보낸 토큰을 검사하는 호출이라, 카카오가 토큰을 거절하면 401로 돌려준다. */
    private JsonObject requestJson(String step, WebClient.RequestHeadersSpec<?> request, String failureMessage,
                                   boolean validateClientToken) {
        try {
            String body = RequestSteps.measure(step,
                    () -> request.retrieve().bodyToMono(String.class).block(KAKAO_REQUEST_TIMEOUT));
            return JsonParser.parseString(body).getAsJsonObject();
        } catch (WebClientResponseException e) {
            if (validateClientToken && isRejectedToken(e)) {
                log.info("Kakao token rejected. status={}, response={}",
                        e.getStatusCode().value(), e.getResponseBodyAsString());
                throw new AuthenticationFailedException("유효하지 않은 카카오 액세스 토큰입니다.");
            }
            log.warn("Kakao API failed. reason={}, status={}, response={}",
                    failureMessage, e.getStatusCode().value(), e.getResponseBodyAsString());
            throw new KakaoApiException(HttpStatus.BAD_GATEWAY, failureMessage);
        } catch (RuntimeException e) {
            log.warn("Kakao API request failed. reason={}", failureMessage, e);
            throw new KakaoApiException(HttpStatus.BAD_GATEWAY, failureMessage);
        }
    }

    private boolean isRejectedToken(WebClientResponseException e) {
        if (e.getStatusCode().value() == 401) {
            return true;
        }
        return e.getStatusCode().value() == 400 && "-2".equals(errorCode(e));
    }

    /** 오류 본문의 code. 본문이 JSON이 아니거나 값이 없으면 null */
    private String errorCode(WebClientResponseException e) {
        try {
            return optionalString(JsonParser.parseString(e.getResponseBodyAsString()).getAsJsonObject(), "code", null);
        } catch (RuntimeException parseFailure) {
            return null;
        }
    }

    private long requiredLong(JsonObject jsonObject, String key, String errorMessage) {
        try {
            return Long.parseLong(requiredString(jsonObject, key, errorMessage));
        } catch (NumberFormatException e) {
            throw new KakaoApiException(HttpStatus.BAD_GATEWAY, errorMessage);
        }
    }

    private String requiredString(JsonObject jsonObject, String key, String errorMessage) {
        String value = optionalString(jsonObject, key, null);
        if (value == null || value.isBlank()) {
            throw new KakaoApiException(HttpStatus.BAD_GATEWAY, errorMessage);
        }
        return value;
    }

    private String optionalString(JsonObject jsonObject, String key, String defaultValue) {
        JsonElement value = jsonObject.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : defaultValue;
    }
}
