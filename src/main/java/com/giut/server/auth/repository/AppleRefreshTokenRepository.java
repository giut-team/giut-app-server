package com.giut.server.auth.repository;

import com.giut.server.auth.entity.AppleRefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface AppleRefreshTokenRepository extends JpaRepository<AppleRefreshToken, Long> {
    Optional<AppleRefreshToken> findByUser_IdAndClientId(Long userId, String clientId);
}
