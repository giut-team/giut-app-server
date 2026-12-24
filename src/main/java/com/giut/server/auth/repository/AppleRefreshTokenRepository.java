package com.giut.server.auth.repository;

import com.giut.server.auth.entity.AppleRefreshToken;
import com.giut.server.user.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface AppleRefreshTokenRepository extends JpaRepository<AppleRefreshToken, Long> {
    Optional<AppleRefreshToken> findByUser_IdAndClientId(Long userId, String clientId);

    List<AppleRefreshToken> findByUser_StatusOrderById(User.Status status);

    @Modifying
    @Query("update AppleRefreshToken t set t.user = :to where t.user = :from")
    void moveAll(@Param("from") User from, @Param("to") User to);

    /** 폐기하는 사이 로그인이 새 토큰으로 바꿨으면 지우지 않는다. 새 토큰은 다음 실행에서 폐기한다. */
    @Transactional
    @Modifying
    @Query("delete from AppleRefreshToken t where t.id = :id and t.encryptedToken = :encryptedToken")
    void deleteRevoked(@Param("id") Long id, @Param("encryptedToken") String encryptedToken);
}
