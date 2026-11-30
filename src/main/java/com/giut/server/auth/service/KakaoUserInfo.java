package com.giut.server.auth.service;

/** 카카오 사용자 정보 API에서 기웃 회원 처리에 필요한 값만 담는다. */
record KakaoUserInfo(String providerId, String email, String nickname) {
}
