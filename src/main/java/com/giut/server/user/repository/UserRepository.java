package com.giut.server.user.repository;

import com.giut.server.user.entity.User;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Collection;
import java.util.List;

public interface UserRepository extends JpaRepository<User, Long> {

    @Query("select new com.giut.server.auth.security.RequestUserStatus(u.id, u.status, u.tokenVersion, u.universityVerifiedAt) from User u where u.id = :userId")
    Optional<com.giut.server.auth.security.RequestUserStatus> findRequestUserStatus(@Param("userId") Long userId);

    boolean existsByEmailAndRole(String email, User.Role role);

    boolean existsByIdAndUniversityVerifiedAtIsNotNull(Long id);

    boolean existsByIdAndRoleAndStatus(Long id, User.Role role, User.Status status);

    boolean existsByIdAndStatus(Long id, User.Status status);

    Optional<User> findByEmailAndRole(String email, User.Role role);

    // User 행을 사용자 범위 뮤텍스로 빌려 써서, 같은 사용자에 대한 동시 요청이 서로의
    // 조회-수정 결과를 덮어쓰지 않도록 직렬화한다(예: 포트폴리오 쇼케이스 순서 재배치).
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :userId")
    Optional<User> findByIdForUpdate(@Param("userId") Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id in :ids order by u.id")
    List<User> findAllByIdsForUpdate(@Param("ids") List<Long> ids);


    Optional<User> findByUniversityEmailHash(String universityEmailHash);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "0"))
    @Query("select u from User u where u.id = :userId")
    Optional<User> findByIdForChat(@Param("userId") Long userId);

    Optional<User> findByKakaoId(String kakaoId);

    Optional<User> findByAppleId(String appleId);

    List<User> findAllByIdInAndStatus(Collection<Long> ids, User.Status status);

    boolean existsByIdAndStatusAndKakaoId(Long id, User.Status status, String kakaoId);

    List<KakaoUnlinkTarget> findByStatusAndKakaoIdIsNotNullAndKakaoUnlinkedAtIsNullOrderById(User.Status status);

    long countByStatusAndKakaoIdIsNotNullAndKakaoUnlinkedAtIsNullAndUpdatedAtBefore(
            User.Status status, LocalDateTime updatedBefore);

    /**
     * 연결을 끊었으면 카카오 회원 ID는 더 필요 없으므로 함께 지운다.
     * 개인정보가 남아 있는 예전 탈퇴 회원(oauthProviderId가 있음)은 다시 로그인할 때 찾아서 지울 수 있게 남긴다.
     */
    @Transactional
    @Modifying
    @Query("""
            update User u set u.kakaoUnlinkedAt = :unlinkedAt,
                u.kakaoId = case when u.oauthProviderId is null then null else u.kakaoId end
            where u.id = :userId
            """)
    void markKakaoUnlinked(@Param("userId") Long userId, @Param("unlinkedAt") LocalDateTime unlinkedAt);
}
