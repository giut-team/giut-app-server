package com.giut.server.auth.service;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.giut.server.auth.exception.AppleApiException;
import com.giut.server.auth.exception.AuthenticationFailedException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.time.Duration;

@Slf4j
@Service
@RequiredArgsConstructor
public class AppleTokenClient {

    private static final String APPLE_TOKEN_URL = "https://appleid.apple.com/auth/token";
    private static final Duration APPLE_REQUEST_TIMEOUT = Duration.ofSeconds(5);

    private final WebClient webClient;
    private final AppleClientSecretProvider appleClientSecretProvider;

    /** @param redirectUri 인가 요청에 쓴 값. 네이티브 앱 인증처럼 쓰지 않았으면 null */
    public AppleTokenResponse exchangeAuthorizationCode(String authorizationCode, String clientId, String redirectUri) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", clientId);
        form.add("client_secret", appleClientSecretProvider.createClientSecret(clientId));
        form.add("code", authorizationCode);
        if (redirectUri != null) {
            form.add("redirect_uri", redirectUri);
        }

        try {
            String responseBody = webClient.post()
                    .uri(APPLE_TOKEN_URL)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(BodyInserters.fromFormData(form))
                    .retrieve()
                    .bodyToMono(String.class)
                    .block(APPLE_REQUEST_TIMEOUT);

            if (responseBody == null) {
                throw new AppleApiException(HttpStatus.BAD_GATEWAY, "Apple 토큰 응답이 비어 있습니다.");
            }

            JsonObject response = JsonParser.parseString(responseBody).getAsJsonObject();
            String identityToken = stringField(response, "id_token");
            if (identityToken == null) {
                throw new AppleApiException(HttpStatus.BAD_GATEWAY, "Apple identity token이 없습니다.");
            }
            String refreshToken = stringField(response, "refresh_token");
            if (refreshToken == null) {
                log.warn("Apple token response has no refresh_token. clientId={}", clientId);
            }

            return new AppleTokenResponse(identityToken, refreshToken);
        } catch (AppleApiException e) {
            throw e;
        } catch (WebClientResponseException e) {
            // Apple은 서버 설정 오류(invalid_client 등)에도 400을 주므로 본문의 error로 구분한다.
            String error = errorField(e, "error");
            String description = errorField(e, "error_description");
            if ("invalid_grant".equals(error)) {
                log.info("Apple authorization code rejected. description={}", description);
                throw new AuthenticationFailedException("만료되었거나 유효하지 않은 Apple 인가 코드입니다.");
            }
            log.warn("Apple token exchange failed. status={}, error={}, description={}",
                    e.getStatusCode().value(), error, description);
            throw new AppleApiException(HttpStatus.BAD_GATEWAY, "Apple 토큰 교환에 실패했습니다.");
        } catch (Exception e) {
            throw new AppleApiException(HttpStatus.BAD_GATEWAY, "Apple 토큰 교환에 실패했습니다.");
        }
    }

    /** 오류 본문의 값. 본문이 JSON이 아니거나 값이 없으면 null */
    private String errorField(WebClientResponseException e, String name) {
        try {
            return stringField(JsonParser.parseString(e.getResponseBodyAsString()).getAsJsonObject(), name);
        } catch (RuntimeException parseFailure) {
            return null;
        }
    }

    /** 값이 없거나 비어 있으면 null */
    private static String stringField(JsonObject json, String name) {
        JsonElement value = json.get(name);
        return value == null || value.isJsonNull() || value.getAsString().isBlank() ? null : value.getAsString();
    }

    /** @param refreshToken 탈퇴할 때 Apple 연결을 끊는 데 쓴다. Apple이 주지 않았으면 null */
    public record AppleTokenResponse(String identityToken, String refreshToken) {
    }
}
