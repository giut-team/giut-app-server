package com.giut.server.auth.service;

import com.giut.server.auth.entity.LoginSession;
import com.giut.server.auth.repository.LoginSessionRepository;
import com.giut.server.auth.security.JwtProvider;
import com.giut.server.global.alert.DiscordAlertService;
import com.giut.server.user.entity.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

/** 카카오·Apple 로그인을 한 건씩 기록하고, 기록에 묶인 리프레시 토큰을 발급한다. */
@Slf4j
@Service
@RequiredArgsConstructor
class LoginSessionService {

    private final LoginSessionRepository loginSessionRepository;
    private final JwtProvider jwtProvider;
    private final Clock clock;
    private final DiscordAlertService discordAlertService;

    @Value("${jwt.refresh-expiration-time}")
    private long refreshTokenLifetimeMillis;

    /** @return 이 로그인의 첫 리프레시 토큰 */
    @Transactional
    String start(User user) {
        Instant now = clock.instant();
        LoginSession session = loginSessionRepository.save(
                LoginSession.start(user, now, now.plusMillis(refreshTokenLifetimeMillis)));
        return jwtProvider.generateRefreshToken(user, session);
    }

    /**
     * 받은 토큰을 새 리프레시 토큰으로 바꾼다. 이미 쓴 토큰이면 유출된 것으로 보고 이 로그인만 끊는다.
     *
     * @return 끊긴 로그인이면 빈 값. 여기서 예외를 던지면 로그인을 끊은 것까지 롤백되므로 호출한 쪽에서 거절한다.
     */
    @Transactional
    Optional<String> rotate(User user, JwtProvider.RefreshTokenClaims claims) {
        // 같은 토큰으로 동시에 갱신해도 순번이 한 번만 오르도록 잠근다.
        LoginSession session = loginSessionRepository.findByIdForUpdate(claims.sessionId()).orElse(null);
        if (session == null) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        if (session.isLatest(claims.sequence())) {
            session.rotate(now, now.plusMillis(refreshTokenLifetimeMillis));
        } else if (!session.isRetry(claims.sequence(), now)) {
            loginSessionRepository.delete(session);
            log.warn("Login session revoked by reused refresh token. userId={}, sessionId={}",
                    user.getId(), session.getId());
            return Optional.empty();
        }
        return Optional.of(jwtProvider.generateRefreshToken(user, session));
    }

    /** 만료된 기록에 묶인 토큰은 함께 만료돼 더 쓸 수 없으므로 지운다. */
    @Scheduled(initialDelayString = "5m", fixedDelayString = "1h")
    void deleteExpired() {
        try {
            loginSessionRepository.deleteExpired(clock.instant());
        } catch (RuntimeException e) {
            log.error("Expired login session cleanup failed. It will run again in an hour.", e);
            discordAlertService.notifyJobError("만료된 로그인 기록 정리", e);
        }
    }
}
