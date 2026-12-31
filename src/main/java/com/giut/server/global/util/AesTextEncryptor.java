package com.giut.server.global.util;

import org.springframework.security.crypto.encrypt.AesBytesEncryptor;
import org.springframework.security.crypto.encrypt.AesBytesEncryptor.CipherAlgorithm;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** 문자열을 DB에 저장할 수 있게 AES-256-GCM으로 암호화한다. 같은 값도 암호화할 때마다 결과가 달라 DB에서 비교할 수 없다. */
public final class AesTextEncryptor {

    private static final int KEY_BYTES = 32;

    private final AesBytesEncryptor encryptor;

    /** @param settingName 키가 잘못됐을 때 오류에 적을 설정 이름 */
    public AesTextEncryptor(String encodedKey, String settingName) {
        this.encryptor = new AesBytesEncryptor(new SecretKeySpec(readKey(encodedKey, settingName), "AES"),
                CipherAlgorithm.GCM.defaultIvGenerator(), CipherAlgorithm.GCM);
    }

    public String encrypt(String text) {
        return Base64.getEncoder().encodeToString(encryptor.encrypt(text.getBytes(StandardCharsets.UTF_8)));
    }

    public String decrypt(String encryptedText) {
        return new String(encryptor.decrypt(Base64.getDecoder().decode(encryptedText)), StandardCharsets.UTF_8);
    }

    /** 설정 오류가 입력 오류로 처리되지 않도록 IllegalArgumentException을 밖으로 내보내지 않는다. */
    private static byte[] readKey(String encodedKey, String settingName) {
        try {
            byte[] key = Base64.getDecoder().decode(encodedKey);
            if (key.length == KEY_BYTES) {
                return key;
            }
        } catch (IllegalArgumentException ignored) {
            // 아래에서 같은 설정 오류로 알린다.
        }
        throw new IllegalStateException(settingName + "에 32바이트 키를 Base64로 설정하세요.");
    }
}
