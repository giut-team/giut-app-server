package com.giut.server.auth.security;

import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.Resource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;

import java.io.IOException;
import java.net.URI;
import java.net.MalformedURLException;
import java.time.Duration;

/** Apple 공개키(JWKS)를 1시간 캐시한다. 모르는 kid가 오면 nimbus가 다시 받고, 다시 받기는 30초에 한 번으로 제한된다. */
@Configuration
public class AppleJwkSourceConfig {

    private static final String APPLE_PUBLIC_KEYS_URL = "https://appleid.apple.com/auth/keys";
    private static final Duration APPLE_REQUEST_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration CACHE_TIME_TO_LIVE = Duration.ofHours(1);

    @Bean
    JWKSource<SecurityContext> appleJwkSource(WebClient webClient) throws MalformedURLException {
        return create(webClient);
    }

    public static JWKSource<SecurityContext> create(WebClient webClient) throws MalformedURLException {
        return JWKSourceBuilder.<SecurityContext>create(URI.create(APPLE_PUBLIC_KEYS_URL).toURL(), url -> {
                    String body = webClient.get().uri(url.toString()).retrieve()
                            .bodyToMono(String.class)
                            .block(APPLE_REQUEST_TIMEOUT);
                    if (body == null) {
                        throw new IOException("Apple 공개키 응답이 비어 있습니다.");
                    }
                    return new Resource(body, MediaType.APPLICATION_JSON_VALUE);
                })
                .cache(CACHE_TIME_TO_LIVE.toMillis(), JWKSourceBuilder.DEFAULT_CACHE_REFRESH_TIMEOUT)
                .build();
    }
}
