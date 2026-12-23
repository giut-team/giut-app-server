package com.giut.server.auth.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.encrypt.AesBytesEncryptor;
import org.springframework.security.crypto.encrypt.AesBytesEncryptor.CipherAlgorithm;
import org.springframework.stereotype.Component;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** Apple refresh token을 DB에 저장할 수 있게 AES-256-GCM으로 암호화한다. */
@Component
class AppleTokenEncryptor {

    private static final int KEY_BYTES = 32;

    private final String encodedKey;

    AppleTokenEncryptor(@Value("${apple.token-encryption-key:}") String encodedKey) {
        this.encodedKey = encodedKey;
    }

    String encrypt(String token) {
        return Base64.getEncoder().encodeToString(encryptor().encrypt(token.getBytes(StandardCharsets.UTF_8)));
    }

    String decrypt(String encryptedToken) {
        return new String(encryptor().decrypt(Base64.getDecoder().decode(encryptedToken)), StandardCharsets.UTF_8);
    }

    private AesBytesEncryptor encryptor() {
        return new AesBytesEncryptor(new SecretKeySpec(readKey(), "AES"),
                CipherAlgorithm.GCM.defaultIvGenerator(), CipherAlgorithm.GCM);
    }

    /** 설정 오류가 토큰 오류(401)로 처리되지 않도록 IllegalArgumentException을 밖으로 내보내지 않는다. */
    private byte[] readKey() {
        try {
            byte[] key = Base64.getDecoder().decode(encodedKey);
            if (key.length == KEY_BYTES) {
                return key;
            }
        } catch (IllegalArgumentException ignored) {
            // 아래에서 같은 설정 오류로 알린다.
        }
        throw new IllegalStateException("apple.token-encryption-key에 32바이트 키를 Base64로 설정하세요.");
    }
}
