package com.giut.server.auth.repository;

import java.util.List;
import com.giut.server.auth.entity.LoginSession;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

public interface LoginSessionRepository extends JpaRepository<LoginSession, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from LoginSession s where s.id = :id")
    Optional<LoginSession> findByIdForUpdate(@Param("id") Long id);

    @Query(value = "SELECT id FROM login_sessions WHERE expires_at < :now ORDER BY id FOR UPDATE", nativeQuery = true)
    List<Long> lockExpiredIds(@Param("now") Instant now);

    @Modifying
    @Query("delete from LoginSession s where s.user.id = :userId")
    void deleteAllForUser(@Param("userId") Long userId);

    @Transactional
    @Modifying
    @Query("delete from LoginSession s where s.expiresAt < :now")
    void deleteExpired(@Param("now") Instant now);
}
