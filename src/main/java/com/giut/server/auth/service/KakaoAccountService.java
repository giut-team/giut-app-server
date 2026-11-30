package com.giut.server.auth.service;

import com.giut.server.auth.dto.response.LoginResponse;
import com.giut.server.auth.exception.AuthenticationFailedException;
import com.giut.server.auth.security.JwtProvider;
import com.giut.server.global.exception.ConflictException;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 카카오에서 검증한 사용자로 기웃 회원을 찾거나 만들고 기웃 토큰을 발급한다. 검증 없이 부를 수 없도록 {@link KakaoService}에서만 쓴다. */
@Service
@RequiredArgsConstructor
class KakaoAccountService {

    private final UserRepository userRepository;
    private final JwtProvider jwtProvider;

    @Transactional
    LoginResponse login(KakaoUserInfo kakaoUserInfo) {
        User user = userRepository.findByOauthProviderAndOauthProviderId(
                        User.OAuthProvider.KAKAO,
                        kakaoUserInfo.providerId()
                )
                .orElseGet(() -> createKakaoUser(kakaoUserInfo));

        if (user.getStatus() != User.Status.ACTIVE) {
            throw new AuthenticationFailedException("로그인할 수 없는 사용자 상태입니다.");
        }

        return new LoginResponse(
                user.getId(),
                user.getEmail(),
                user.getNickname(),
                user.getRole(),
                jwtProvider.generateAccessToken(user),
                jwtProvider.generateRefreshToken(user),
                "Bearer"
        );
    }

    private User createKakaoUser(KakaoUserInfo kakaoUserInfo) {
        if (userRepository.existsByEmail(kakaoUserInfo.email())) {
            throw new ConflictException("이미 동일한 이메일로 가입된 계정이 있습니다.");
        }

        User user = User.createOAuthUser(
                kakaoUserInfo.email(),
                kakaoUserInfo.nickname(),
                User.OAuthProvider.KAKAO,
                kakaoUserInfo.providerId()
        );
        return userRepository.save(user);
    }
}
