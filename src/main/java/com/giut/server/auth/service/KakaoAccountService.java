package com.giut.server.auth.service;

import com.giut.server.auth.dto.response.LoginResponse;
import com.giut.server.auth.exception.AuthenticationFailedException;
import com.giut.server.auth.security.JwtProvider;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.user.service.UserEmailEncryptor;
import com.giut.server.user.service.UserWithdrawalService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 카카오에서 검증한 사용자로 기웃 회원을 찾거나 만들고 기웃 토큰을 발급한다. 검증 없이 부를 수 없도록 {@link KakaoService}에서만 쓴다. */
@Service
@RequiredArgsConstructor
class KakaoAccountService {

    private final UserRepository userRepository;
    private final UserWithdrawalService userWithdrawalService;
    private final JwtProvider jwtProvider;
    private final LoginSessionService loginSessionService;
    private final UserEmailEncryptor userEmailEncryptor;

    @Transactional
    LoginResponse login(KakaoUserInfo kakaoUserInfo) {
        User user = userRepository.findByKakaoId(kakaoUserInfo.providerId()).orElse(null);
        if (user == null || user.getStatus() == User.Status.DELETED) {
            user = join(user, kakaoUserInfo);
        }

        if (user.getStatus() != User.Status.ACTIVE) {
            throw new AuthenticationFailedException("로그인할 수 없는 사용자 상태입니다.");
        }

        return new LoginResponse(
                user.getId(),
                userEmailEncryptor.decrypt(user.getEmail()),
                user.getNickname(),
                user.getRole(),
                jwtProvider.generateAccessToken(user),
                loginSessionService.start(user),
                "Bearer"
        );
    }

    /** @param withdrawn 같은 카카오 계정을 쓰다가 탈퇴한 회원. 없으면 null */
    private User join(User withdrawn, KakaoUserInfo kakaoUserInfo) {
        if (withdrawn != null) {
            userWithdrawalService.releaseSocialId(withdrawn, User.OAuthProvider.KAKAO);
        }
        return createKakaoUser(kakaoUserInfo);
    }

    private User createKakaoUser(KakaoUserInfo kakaoUserInfo) {
        User user = User.createOAuthUser(
                userEmailEncryptor.encrypt(kakaoUserInfo.email()),
                kakaoUserInfo.nickname(),
                User.OAuthProvider.KAKAO,
                kakaoUserInfo.providerId()
        );
        return userRepository.save(user);
    }
}
