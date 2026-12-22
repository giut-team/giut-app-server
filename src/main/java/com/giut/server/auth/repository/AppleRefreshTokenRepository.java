package com.giut.server.auth.repository;

import com.giut.server.auth.entity.AppleRefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AppleRefreshTokenRepository extends JpaRepository<AppleRefreshToken, Long> {
}
