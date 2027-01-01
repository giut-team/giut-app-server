package com.giut.server.user.service;

import com.giut.server.global.util.AesTextEncryptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 일반 회원의 가입 이메일을 암호화해 저장하고, 필요할 때 원문으로 되돌린다. 키를 바꾸면 이미 저장한 이메일을 읽을 수 없다. */
@Component
public class UserEmailEncryptor {

    private final AesTextEncryptor encryptor;

    public UserEmailEncryptor(@Value("${user-email.encryption-key}") String encodedKey) {
        this.encryptor = new AesTextEncryptor(encodedKey, "USER_EMAIL_ENCRYPTION_KEY");
    }

    public String encrypt(String email) {
        return encryptor.encrypt(email);
    }

    /** 배포 중에 이전 버전 서버가 원문으로 저장한 회원도 로그인할 수 있게, @가 있으면 원문으로 보고 그대로 돌려준다. */
    public String decrypt(String storedEmail) {
        return storedEmail.contains("@") ? storedEmail : encryptor.decrypt(storedEmail);
    }
}
