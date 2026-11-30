package com.giut.server.auth.service;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.giut.server.auth.dto.response.LoginResponse;
import com.giut.server.user.entity.User;
import com.giut.server.auth.exception.AuthenticationFailedException;
import com.giut.server.global.exception.ConflictException;
import com.giut.server.auth.exception.KakaoApiException;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.auth.security.JwtProvider;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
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
    private static final String KAKAO_USER_INFO_URL = "https://kapi.kakao.com/v2/user/me";
    private static final Duration KAKAO_REQUEST_TIMEOUT = Duration.ofSeconds(5);

    private final UserRepository userRepository;
    private final JwtProvider jwtProvider;
    private final WebClient webClient;

    @Value("${kakao.rest-api-key}")
    private String restApiKey;

    @Value("${kakao.redirect-uri}")
    private String redirectUri;

    @Value("${kakao.client-secret:}")
    private String clientSecret;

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

    @Transactional
    public LoginResponse login(String authorizationCode) {
        String kakaoAccessToken = getAccessToken(authorizationCode);
        KakaoUserInfo kakaoUserInfo = getUserInfo(kakaoAccessToken);

        User user = userRepository.findByOauthProviderAndOauthProviderId(
                        User.OAuthProvider.KAKAO,
                        kakaoUserInfo.providerId()
                )
                .orElseGet(() -> createKakaoUser(kakaoUserInfo));

        if (user.getStatus() != User.Status.ACTIVE) {
            throw new AuthenticationFailedException("로그인할 수 없는 사용자 상태입니다.");
        }

        return new LoginResponse(
                user.getId(),
                user.getEmail(),
                user.getNickname(),
                user.getRole(),
                jwtProvider.generateAccessToken(user),
                jwtProvider.generateRefreshToken(user),
                "Bearer"
        );
    }

    private User createKakaoUser(KakaoUserInfo kakaoUserInfo) {
        if (userRepository.existsByEmail(kakaoUserInfo.email())) {
            throw new ConflictException("이미 동일한 이메일로 가입된 계정이 있습니다.");
        }

        User user = User.createOAuthUser(
                kakaoUserInfo.email(),
                kakaoUserInfo.nickname(),
                User.OAuthProvider.KAKAO,
                kakaoUserInfo.providerId()
        );
        return userRepository.save(user);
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
                .body(BodyInserters.fromFormData(form)), "카카오 토큰 발급에 실패했습니다.");
        return requiredString(tokenResponse, "access_token", "카카오 액세스 토큰이 없습니다.");
    }

    private KakaoUserInfo getUserInfo(String accessToken) {
        JsonObject response = requestJson(webClient.get().uri(KAKAO_USER_INFO_URL)
                .headers(headers -> headers.setBearerAuth(accessToken)), "카카오 사용자 정보 조회에 실패했습니다.");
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

    private JsonObject requestJson(WebClient.RequestHeadersSpec<?> request, String failureMessage) {
        try {
            String body = request.retrieve().bodyToMono(String.class).block(KAKAO_REQUEST_TIMEOUT);
            return JsonParser.parseString(body).getAsJsonObject();
        } catch (WebClientResponseException e) {
            log.warn("Kakao API failed. reason={}, status={}, response={}",
                    failureMessage, e.getStatusCode().value(), e.getResponseBodyAsString());
            throw new KakaoApiException(HttpStatus.BAD_GATEWAY, failureMessage);
        } catch (RuntimeException e) {
            log.warn("Kakao API request failed. reason={}", failureMessage, e);
            throw new KakaoApiException(HttpStatus.BAD_GATEWAY, failureMessage);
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
        return value == null || value.isJsonNull() ? defaultValue : value.getAsString();
    }

    private record KakaoUserInfo(String providerId, String email, String nickname) {
    }
}
