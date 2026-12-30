package com.giut.server.user.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;

/** 학교 이메일을 원문 대신 저장하고 비교할 HMAC 값으로 바꾼다. 키를 바꾸면 이미 저장한 값과 비교할 수 없다. */
@Component
public class UniversityEmailHasher {

    private static final String ALGORITHM = "HmacSHA256";
    private static final int KEY_BYTES = 32;

    private final SecretKey key;

    public UniversityEmailHasher(@Value("${university-email.hash-key}") String encodedKey) {
        this.key = readKey(encodedKey);
    }

    public String hash(String email) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(normalize(email).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("학교 이메일의 HMAC을 계산할 수 없습니다.", e);
        }
    }

    /**
     * 대소문자만 다른 주소를 같은 이메일로 본다.
     * 저장한 값의 기준이라 규칙을 바꾸면 기존 회원과 비교할 수 없다.
     */
    static String normalize(String email) {
        return email.toLowerCase(Locale.ROOT);
    }

    private static SecretKey readKey(String encodedKey) {
        try {
            byte[] key = Base64.getDecoder().decode(encodedKey);
            if (key.length == KEY_BYTES) {
                return new SecretKeySpec(key, ALGORITHM);
            }
        } catch (IllegalArgumentException ignored) {
            // 아래에서 같은 설정 오류로 알린다.
        }
        throw new IllegalStateException("UNIVERSITY_EMAIL_HASH_KEY에 32바이트 키를 Base64로 설정하세요.");
    }
}
