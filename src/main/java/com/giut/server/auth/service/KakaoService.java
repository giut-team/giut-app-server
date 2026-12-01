package com.giut.server.auth.service;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.giut.server.auth.dto.response.LoginResponse;
import com.giut.server.auth.exception.AuthenticationFailedException;
import com.giut.server.auth.exception.KakaoApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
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
        JsonObject tokenInfo = requestJson(webClient.get().uri(KAKAO_TOKEN_INFO_URL)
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

    private LoginResponse loginMember(KakaoUserInfo userInfo) {
        try {
            return kakaoAccountService.login(userInfo);
        } catch (DataIntegrityViolationException e) {
            ConstraintViolationException violation = findUniqueViolation(e);
            if (violation == null) {
                throw e;
            }
            // 같은 회원의 첫 로그인이 동시에 들어와 다른 요청이 먼저 저장했다. 롤백된 뒤 새 트랜잭션에서 다시 조회하면
            // 같은 카카오 계정은 그 회원으로 로그인되고, 다른 계정과 이메일이 겹친 경우는 409가 된다.
            log.info("Kakao login retried after unique constraint conflict. constraint={}", violation.getConstraintName());
            return kakaoAccountService.login(userInfo);
        }
    }

    /** Spring이 Hibernate 예외를 한 겹 더 감싸 변환하는 경로가 있어 cause 체인 전체에서 찾는다. */
    private static ConstraintViolationException findUniqueViolation(Throwable t) {
        for (; t != null; t = t.getCause()) {
            if (t instanceof ConstraintViolationException violation
                    && violation.getKind() == ConstraintViolationException.ConstraintKind.UNIQUE) {
                return violation;
            }
        }
        return null;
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

        JsonObject tokenResponse = requestJson(webClient.post().uri(KAKAO_TOKEN_URL)
                .body(BodyInserters.fromFormData(form)), "카카오 토큰 발급에 실패했습니다.", false);
        return requiredString(tokenResponse, "access_token", "카카오 액세스 토큰이 없습니다.");
    }

    private KakaoUserInfo getUserInfo(String accessToken, boolean validateClientToken) {
        JsonObject response = requestJson(webClient.get().uri(KAKAO_USER_INFO_URL)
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
    private JsonObject requestJson(WebClient.RequestHeadersSpec<?> request, String failureMessage,
                                   boolean validateClientToken) {
        try {
            String body = request.retrieve().bodyToMono(String.class).block(KAKAO_REQUEST_TIMEOUT);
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
        if (e.getStatusCode().value() != 400) {
            return false;
        }
        try {
            JsonObject error = JsonParser.parseString(e.getResponseBodyAsString()).getAsJsonObject();
            return "-2".equals(optionalString(error, "code", null));
        } catch (RuntimeException ignored) {
            return false;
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
