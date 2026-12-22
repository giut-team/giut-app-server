package com.giut.server.auth.service;

import com.giut.server.auth.dto.response.LoginResponse;
import com.giut.server.auth.entity.AppleRefreshToken;
import com.giut.server.auth.exception.AuthenticationFailedException;
import com.giut.server.auth.repository.AppleRefreshTokenRepository;
import com.giut.server.auth.security.JwtProvider;
import com.giut.server.global.exception.ConflictException;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Apple에서 검증한 사용자로 기웃 회원을 찾거나 만들고 기웃 토큰을 발급한다. 검증 없이 부를 수 없도록 {@link AppleService}에서만 쓴다. */
@Service
@RequiredArgsConstructor
class AppleAccountService {

    private final UserRepository userRepository;
    private final JwtProvider jwtProvider;
    private final AppleRefreshTokenRepository appleRefreshTokenRepository;
    private final AppleTokenEncryptor appleTokenEncryptor;

    /** @param refreshToken Apple이 주지 않았으면 null. 이미 저장한 토큰은 그대로 둔다. */
    @Transactional
    LoginResponse login(String appleUserId, String email, String fullName, String clientId, String refreshToken) {
        User user = userRepository.findByOauthProviderAndOauthProviderId(User.OAuthProvider.APPLE, appleUserId)
                .orElseGet(() -> {
                    if (email == null || email.isBlank()) {
                        throw new AuthenticationFailedException("Apple 계정 이메일 정보를 확인할 수 없습니다.");
                    }
                    return createAppleUser(appleUserId, email, fullName);
                });

        if (user.getStatus() != User.Status.ACTIVE) {
            throw new AuthenticationFailedException("로그인할 수 없는 사용자 상태입니다.");
        }
        if (refreshToken != null) {
            saveRefreshToken(user, clientId, refreshToken);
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

    private void saveRefreshToken(User user, String clientId, String refreshToken) {
        String encryptedToken = appleTokenEncryptor.encrypt(refreshToken);
        appleRefreshTokenRepository.findByUser_IdAndClientId(user.getId(), clientId).ifPresentOrElse(
                saved -> saved.replace(encryptedToken),
                () -> appleRefreshTokenRepository.save(AppleRefreshToken.create(user, clientId, encryptedToken)));
    }

    private User createAppleUser(String appleUserId, String email, String fullName) {
        if (userRepository.existsByEmail(email)) {
            throw new ConflictException("이미 동일한 이메일로 가입된 계정이 있습니다.");
        }

        // Apple은 사용자 이름을 최초 1회 인가 응답에서만 내려주므로, 재시도·이후 로그인에서는 null일 수 있다.
        String nickname = fullName != null && !fullName.isBlank()
                ? truncate(fullName, User.MAX_NICKNAME_LENGTH)
                : "기웃 사용자";

        return userRepository.save(User.createOAuthUser(
                email,
                nickname,
                User.OAuthProvider.APPLE,
                appleUserId
        ));
    }

    private static String truncate(String value, int max) {
        if (value.length() <= max) {
            return value;
        }
        // 이모지처럼 두 칸을 쓰는 문자가 경계에 걸리면 반쪽만 남기지 않고 통째로 뺀다.
        int end = Character.isHighSurrogate(value.charAt(max - 1)) ? max - 1 : max;
        return value.substring(0, end);
    }
}
