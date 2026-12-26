package com.giut.server.auth.repository;

import com.giut.server.auth.entity.AppleRefreshToken;
import com.giut.server.user.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface AppleRefreshTokenRepository extends JpaRepository<AppleRefreshToken, Long> {
    Optional<AppleRefreshToken> findByUser_IdAndClientId(Long userId, String clientId);

    boolean existsByUser_Id(Long userId);

    boolean existsByIdAndUser_Status(Long id, User.Status status);

    List<AppleRefreshToken> findByUser_StatusOrderById(User.Status status);

    /** 웹과 앱의 토큰이 따로 있으므로 토큰이 아니라 회원을 센다. */
    @Query("""
            select count(distinct t.user.id) from AppleRefreshToken t
            where t.user.status = :status and t.user.updatedAt < :updatedBefore
            """)
    long countUsersByStatusAndUpdatedAtBefore(@Param("status") User.Status status,
                                              @Param("updatedBefore") LocalDateTime updatedBefore);

    @Modifying
    @Query("update AppleRefreshToken t set t.user = :to where t.user = :from")
    void moveAll(@Param("from") User from, @Param("to") User to);

    /** 폐기하는 사이 로그인이 새 토큰으로 바꿨으면 지우지 않는다. 새 토큰은 다음 실행에서 폐기한다. */
    @Transactional
    @Modifying
    @Query("delete from AppleRefreshToken t where t.id = :id and t.encryptedToken = :encryptedToken")
    void deleteRevoked(@Param("id") Long id, @Param("encryptedToken") String encryptedToken);

    /**
     * 폐기할 토큰이 더 없는 탈퇴 회원의 Apple 회원 ID를 지운다. 웹과 앱의 토큰이 따로 있어 마지막 토큰까지 기다린다.
     * 개인정보가 남아 있는 예전 탈퇴 회원(oauthProviderId가 있음)은 다시 로그인할 때 찾아서 지울 수 있게 남긴다.
     */
    @Transactional
    @Modifying
    @Query("""
            update User u set u.appleId = null
            where u.id = :userId and u.status = com.giut.server.user.entity.User.Status.DELETED
                and u.oauthProviderId is null
                and not exists (select 1 from AppleRefreshToken t where t.user.id = :userId)
            """)
    void clearAppleIdIfAllRevoked(@Param("userId") Long userId);
}
