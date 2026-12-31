package com.giut.server.auth.service;

import com.giut.server.global.util.AesTextEncryptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Apple refresh token을 DB에 저장할 수 있게 암호화한다. */
@Component
class AppleTokenEncryptor {

    private final String encodedKey;

    AppleTokenEncryptor(@Value("${apple.token-encryption-key:}") String encodedKey) {
        this.encodedKey = encodedKey;
    }

    String encrypt(String token) {
        return encryptor().encrypt(token);
    }

    String decrypt(String encryptedToken) {
        return encryptor().decrypt(encryptedToken);
    }

    /** 키가 없어도 서버와 다른 로그인은 동작하도록 쓸 때 만든다. */
    private AesTextEncryptor encryptor() {
        return new AesTextEncryptor(encodedKey, "apple.token-encryption-key");
    }
}
