package com.giut.server.user.repository;

/** 탈퇴했지만 카카오 연결을 아직 끊지 않은 회원 */
public interface KakaoUnlinkTarget {
    Long getId();
    String getOauthProviderId();
}
