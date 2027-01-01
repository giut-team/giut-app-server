package com.giut.server.auth.service;

import java.time.Instant;
import com.giut.server.notification.service.PushDeviceService;
import com.giut.server.auth.dto.request.LoginRequest;
import com.giut.server.auth.dto.request.SignUpRequest;
import com.giut.server.auth.dto.response.LoginResponse;
import com.giut.server.auth.dto.response.RefreshTokenResponse;
import com.giut.server.auth.dto.response.SignUpResponse;
import com.giut.server.user.entity.User;
import com.giut.server.auth.exception.AuthenticationFailedException;
import com.giut.server.auth.exception.InvalidTokenException;
import com.giut.server.global.exception.ConflictException;
import com.giut.server.global.exception.ForbiddenException;
import com.giut.server.global.exception.ResourceNotFoundException;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.auth.security.JwtProvider;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Locale;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtProvider jwtProvider;
    private final AdminLoginRateLimiter adminLoginRateLimiter;
    private final LoginSessionService loginSessionService;
    private final PushDeviceService pushDevices;

    @Transactional
    public SignUpResponse signUp(Long adminUserId, SignUpRequest request) {
        // 관리자 계정은 누구나 가입할 수 없고, 기존 활성 관리자만 새 관리자를 만들 수 있다.
        // 요청한 관리자를 잠가, 같은 요청이 동시에 와도 둘 다 이메일 중복 확인을 통과하지 않게 한다.
        userRepository.findByIdForUpdate(adminUserId)
                .filter(admin -> admin.getRole() == User.Role.ADMIN && admin.getStatus() == User.Status.ACTIVE)
                .orElseThrow(() -> new ForbiddenException("활성 관리자만 관리자 계정을 생성할 수 있습니다."));

        if (!request.getPassword().equals(request.getConfirmPassword())) {
            throw new IllegalArgumentException("비밀번호가 일치하지 않습니다.");
        }

        if (userRepository.existsByEmailAndRole(request.getEmail(), User.Role.ADMIN)) {
            throw new ConflictException("이미 사용 중인 이메일입니다.");
        }

        String encodedPassword = passwordEncoder.encode(request.getPassword());
        User user = User.createAdmin(
                request.getEmail(),
                encodedPassword,
                request.getNickname()
        );

        User savedUser = userRepository.save(user);

        return new SignUpResponse(
                savedUser.getId(),
                savedUser.getEmail(),
                savedUser.getNickname(),
                savedUser.getRole()
        );
    }

    @Transactional
    public LoginResponse login(LoginRequest request, String clientIp) {
        // 없는 이메일도 똑같이 센다. 있는 계정만 막으면 429로 계정이 있는지 알 수 있다.
        String email = normalizeEmail(request.getEmail());
        adminLoginRateLimiter.acquire(email, clientIp);

        // MySQL은 설정에 따라 admin과 ádmin을 같은 이메일로 찾는다. 글자를 바꿔 횟수 제한을 피하지 못하게 다시 비교한다.
        User user = userRepository.findByEmailAndRole(request.getEmail(), User.Role.ADMIN)
                .filter(admin -> normalizeEmail(admin.getEmail()).equals(email))
                .orElseThrow(() -> new AuthenticationFailedException("이메일 또는 비밀번호가 올바르지 않습니다."));

        // 관리자 이메일이 아닐 때/활성 상태가 아닐 때/비밀번호가 틀렸을 때 메시지를 전부 동일하게 둬서,
        // 어느 조건에서 막혔는지로 계정 존재 여부·권한이 노출되지 않게 한다.
        if (user.getStatus() != User.Status.ACTIVE) {
            throw new AuthenticationFailedException("이메일 또는 비밀번호가 올바르지 않습니다.");
        }

        if (user.getPasswordHash() == null || !passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
            throw new AuthenticationFailedException("이메일 또는 비밀번호가 올바르지 않습니다.");
        }
        adminLoginRateLimiter.succeed(email, clientIp);

        String accessToken = jwtProvider.generateAccessToken(user);
        String refreshToken = jwtProvider.generateRefreshToken(user);

        return new LoginResponse(
                user.getId(),
                user.getEmail(),
                user.getNickname(),
                user.getRole(),
                accessToken,
                refreshToken,
                "Bearer"
        );
    }

    public RefreshTokenResponse refresh(String refreshToken) {
        JwtProvider.RefreshTokenClaims claims = jwtProvider.readRefreshToken(refreshToken);
        User user = userRepository.findById(claims.userId())
                .filter(candidate -> candidate.getOauthProvider() != null
                        && candidate.getRole() == User.Role.STUDENT
                        && candidate.getStatus() == User.Status.ACTIVE
                        && candidate.getTokenVersion() == claims.tokenVersion())
                .orElseThrow(() -> new InvalidTokenException("유효하지 않은 리프레시 토큰입니다."));

        String newRefreshToken = loginSessionService.rotate(user, claims)
                .orElseThrow(() -> new InvalidTokenException("유효하지 않은 리프레시 토큰입니다."));

        return new RefreshTokenResponse(jwtProvider.generateAccessToken(user, claims.sessionId()), newRefreshToken, "Bearer");
    }

    @Transactional
    public void logout(Long userId, String installationId, Long sessionId) {
        // tokenVersion을 올려서, 이미 발급된 access/refresh 토큰을 전부 즉시 무효화한다.
        // 동시 로그아웃 요청이 겹쳐 증가분이 유실되지 않도록 비관적 락으로 조회한다.
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new ResourceNotFoundException("사용자를 찾을 수 없습니다."));
        if (sessionId != null) {
            loginSessionService.revoke(userId, sessionId);
        }
        if (installationId != null) {
            pushDevices.unregister(userId, installationId, Instant.now());
        }
        user.bumpTokenVersion();
    }

    private static String normalizeEmail(String email) {
        return email.toLowerCase(Locale.ROOT);
    }
}
