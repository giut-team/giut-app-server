package com.giut.server.auth.service;

import com.giut.server.auth.entity.LoginSession;
import com.giut.server.auth.repository.LoginSessionRepository;
import com.giut.server.auth.security.JwtProvider;
import com.giut.server.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

/** 카카오·Apple 로그인을 한 건씩 기록하고, 기록에 묶인 리프레시 토큰을 발급한다. */
@Service
@RequiredArgsConstructor
class LoginSessionService {

    private final LoginSessionRepository loginSessionRepository;
    private final JwtProvider jwtProvider;
    private final Clock clock;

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
}
