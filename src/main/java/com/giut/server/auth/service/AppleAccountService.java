package com.giut.server.auth.service;

import com.giut.server.auth.dto.response.LoginResponse;
import com.giut.server.auth.entity.AppleRefreshToken;
import com.giut.server.auth.exception.AuthenticationFailedException;
import com.giut.server.auth.repository.AppleRefreshTokenRepository;
import com.giut.server.auth.security.JwtProvider;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.user.service.UserEmailEncryptor;
import com.giut.server.user.service.UserWithdrawalService;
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
    private final UserWithdrawalService userWithdrawalService;
    private final LoginSessionService loginSessionService;
    private final UserEmailEncryptor userEmailEncryptor;

    /** @param refreshToken Apple이 주지 않았으면 null. 이미 저장한 토큰은 그대로 둔다. */
    @Transactional
    LoginResponse login(String appleUserId, String email, String fullName, String clientId, String refreshToken) {
        User user = userRepository.findByAppleId(appleUserId).orElse(null);
        if (user == null || user.getStatus() == User.Status.DELETED) {
            user = join(user, appleUserId, email, fullName);
        }

        if (user.getStatus() != User.Status.ACTIVE) {
            throw new AuthenticationFailedException("로그인할 수 없는 사용자 상태입니다.");
        }
        if (refreshToken != null) {
            saveRefreshToken(user, clientId, refreshToken);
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

    /** @param withdrawn 같은 Apple 계정을 쓰다가 탈퇴한 회원. 없으면 null */
    private User join(User withdrawn, String appleUserId, String email, String fullName) {
        if (email == null || email.isBlank()) {
            throw new AuthenticationFailedException("Apple 계정 이메일 정보를 확인할 수 없습니다.");
        }
        if (withdrawn == null) {
            return createAppleUser(appleUserId, email, fullName);
        }
        userWithdrawalService.releaseSocialId(withdrawn, User.OAuthProvider.APPLE);
        User joined = createAppleUser(appleUserId, email, fullName);
        // 아직 폐기하지 않은 토큰을 두면 예약 작업이 폐기해 새 회원의 Apple 연결까지 끊긴다.
        appleRefreshTokenRepository.moveAll(withdrawn, joined);
        return joined;
    }

    private void saveRefreshToken(User user, String clientId, String refreshToken) {
        String encryptedToken = appleTokenEncryptor.encrypt(refreshToken);
        appleRefreshTokenRepository.findByUser_IdAndClientId(user.getId(), clientId).ifPresentOrElse(
                saved -> saved.replace(encryptedToken),
                () -> appleRefreshTokenRepository.save(AppleRefreshToken.create(user, clientId, encryptedToken)));
    }

    private User createAppleUser(String appleUserId, String email, String fullName) {
        // Apple은 사용자 이름을 최초 1회 인가 응답에서만 내려주므로, 재시도·이후 로그인에서는 null일 수 있다.
        String nickname = fullName != null && !fullName.isBlank()
                ? truncate(fullName, User.MAX_NICKNAME_LENGTH)
                : "기웃 사용자";

        return userRepository.save(User.createOAuthUser(
                userEmailEncryptor.encrypt(email),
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
