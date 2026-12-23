package com.giut.server.auth.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AppleTokenEncryptorTest {

    private static final String TOKEN = "apple-refresh-token";

    private final AppleTokenEncryptor encryptor = new AppleTokenEncryptor(key("0123456789abcdef0123456789abcdef"));

    @Test
    void encryptsTheSameTokenDifferentlyAndDecryptsBoth() {
        String first = encryptor.encrypt(TOKEN);
        String second = encryptor.encrypt(TOKEN);

        assertThat(first).isNotEqualTo(second);
        assertThat(new String(Base64.getDecoder().decode(first), StandardCharsets.ISO_8859_1)).doesNotContain(TOKEN);
        assertThat(encryptor.decrypt(first)).isEqualTo(TOKEN);
        assertThat(encryptor.decrypt(second)).isEqualTo(TOKEN);
    }

    @Test
    void rejectsAnotherKeyAndTamperedValue() {
        String encrypted = encryptor.encrypt(TOKEN);
        // 첫 바이트(IV)를 바꾸면 인증 없는 방식(CBC)은 오류 없이 다른 값을 돌려준다.
        byte[] tampered = Base64.getDecoder().decode(encrypted);
        tampered[0] ^= 1;

        assertThatThrownBy(() -> new AppleTokenEncryptor(key("ffffffffffffffffffffffffffffffff")).decrypt(encrypted))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> encryptor.decrypt(Base64.getEncoder().encodeToString(tampered)))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void missingKeyIsConfigurationError() {
        assertThatThrownBy(() -> new AppleTokenEncryptor("").encrypt(TOKEN)).isInstanceOf(IllegalStateException.class);
    }

    /** 두 번째 값은 16바이트다. AES-128 키로는 유효해서 길이를 따로 검사하지 않으면 그대로 쓰인다. */
    @ParameterizedTest
    @ValueSource(strings = {"not-base64!", "MDEyMzQ1Njc4OWFiY2RlZg=="})
    void malformedKeyIsConfigurationErrorWithoutRevealingTheKey(String malformedKey) {
        assertThatThrownBy(() -> new AppleTokenEncryptor(malformedKey).encrypt(TOKEN))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining(malformedKey);
    }

    private static String key(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.US_ASCII));
    }
}
