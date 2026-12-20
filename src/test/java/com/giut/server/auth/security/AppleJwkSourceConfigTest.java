package com.giut.server.auth.security;

import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKMatcher;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** Apple 공개키 캐시: Apple이 키를 바꿔 모르는 kid가 오면 캐시가 남아 있어도 다시 받는다. 캐시 재사용과 다시 받기 제한은 AppleWebLoginTest에서 확인한다. */
class AppleJwkSourceConfigTest {

    private final AtomicInteger fetches = new AtomicInteger();
    private final AtomicReference<JWKSet> published = new AtomicReference<>();
    private RSAKey oldKey;
    private RSAKey newKey;
    private JWKSource<SecurityContext> source;

    @BeforeEach
    void setUp() throws Exception {
        oldKey = new RSAKeyGenerator(2048).keyID("old-kid").generate();
        newKey = new RSAKeyGenerator(2048).keyID("new-kid").generate();
        published.set(new JWKSet(oldKey.toPublicJWK()));
        WebClient webClient = WebClient.builder().exchangeFunction(request -> {
            fetches.incrementAndGet();
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body(published.get().toString())
                    .build());
        }).build();
        source = AppleJwkSourceConfig.create(webClient);
    }

    @Test
    void unknownKidFetchesAgainWhenAppleRotatesKeys() throws Exception {
        assertThat(find("old-kid")).hasSize(1);
        published.set(new JWKSet(List.of(oldKey.toPublicJWK(), newKey.toPublicJWK())));

        assertThat(find("new-kid")).extracting(JWK::getKeyID).containsExactly("new-kid");
        assertThat(fetches).hasValue(2);
    }

    private List<JWK> find(String keyId) throws Exception {
        return source.get(new JWKSelector(new JWKMatcher.Builder().keyID(keyId).build()), null);
    }
}
