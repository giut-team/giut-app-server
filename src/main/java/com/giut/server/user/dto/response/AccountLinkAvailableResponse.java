package com.giut.server.user.dto.response;

import com.giut.server.user.entity.User;

/** 공통 오류 응답에 연결할 수 있는 계정의 정보를 더한 409 응답. {@code accountLink}가 있으면 연결할 수 있다. */
public record AccountLinkAvailableResponse(boolean success, String message, int code, AccountLink accountLink) {

    public record AccountLink(User.OAuthProvider provider) {
    }

    public static AccountLinkAvailableResponse of(String message, User.OAuthProvider provider) {
        return new AccountLinkAvailableResponse(false, message, 409, new AccountLink(provider));
    }
}
