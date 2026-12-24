package com.giut.server.user.exception;

import com.giut.server.global.exception.ConflictException;
import com.giut.server.user.entity.User;
import lombok.Getter;

/** 인증번호는 맞았지만 그 학교 이메일로 가입한 계정이 이미 있어, 새로 인증하는 대신 연결할 수 있다. */
@Getter
public class AccountLinkAvailableException extends ConflictException {

    private final User.OAuthProvider provider;

    /** @param provider 기존 계정에 로그인하는 제공자 */
    public AccountLinkAvailableException(User.OAuthProvider provider) {
        super("이미 " + provider.getDisplayName() + "로 가입한 계정이 있습니다.");
        this.provider = provider;
    }
}
