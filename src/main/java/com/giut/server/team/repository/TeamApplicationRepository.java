package com.giut.server.team.repository;

import com.giut.server.team.entity.TeamApplication;
import com.giut.server.user.entity.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import org.springframework.data.domain.Pageable;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface TeamApplicationRepository extends JpaRepository<TeamApplication, Long> {

    boolean existsByTeamIdAndUserIdAndStatus(Long teamId, Long userId, TeamApplication.Status status);

    boolean existsByTeamIdAndUserIdAndTypeAndStatusAndDecidedAtAfter(
            Long teamId, Long userId, TeamApplication.Type type, TeamApplication.Status status, Instant cutoff);

    List<TeamApplication> findAllByTeamIdAndStatus(Long teamId, TeamApplication.Status status);

    /** 팀 잠금을 기다리는 동안 저장된 요청까지 읽도록 잠금 조회를 쓴다. 일반 조회는 기다리기 전의 상태를 읽을 수 있다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select application from TeamApplication application
            where application.teamId in :teamIds and application.userId = :userId and application.status = :status
            """)
    List<TeamApplication> findAllForUpdate(
            @Param("teamIds") Collection<Long> teamIds,
            @Param("userId") Long userId,
            @Param("status") TeamApplication.Status status
    );

    List<TeamApplication> findAllByUserIdOrderByAppliedAtDesc(Long userId);

    List<TeamApplication> findAllByUserIdAndStatus(Long userId, TeamApplication.Status status);

    @Query("""
            select application.teamId as teamId, count(application.id) as applicationCount
            from TeamApplication application
            join User account on account.id = application.userId and account.status = :userStatus
            where application.teamId in :teamIds and application.type = :type and application.status = :status
            group by application.teamId
            """)
    List<TeamApplicationCount> countByTeamIdsAndTypeAndStatusAndUserStatus(
            @Param("teamIds") Collection<Long> teamIds,
            @Param("type") TeamApplication.Type type,
            @Param("status") TeamApplication.Status status,
            @Param("userStatus") User.Status userStatus
    );

    @Query("select application.id as id, application.status as status from TeamApplication application where application.id in :ids")
    List<TeamApplicationStatus> findStatusesByIdIn(@Param("ids") Collection<Long> ids);

    interface TeamApplicationStatus {
        Long getId();
        TeamApplication.Status getStatus();
    }

    interface TeamApplicationCount {
        Long getTeamId();
        long getApplicationCount();
    }

    @Query("""
            select application as application, account.nickname as applicantNickname
            from TeamApplication application
            join User account on account.id = application.userId and account.status = :userStatus
            where application.teamId = :teamId and application.type = :type and application.status = :status
            order by application.appliedAt desc, application.id desc
            """)
    List<PendingApplicationDetails> findPendingApplicationDetails(
            @Param("teamId") Long teamId,
            @Param("type") TeamApplication.Type type,
            @Param("status") TeamApplication.Status status,
            @Param("userStatus") User.Status userStatus
    );

    interface PendingApplicationDetails {
        TeamApplication getApplication();
        String getApplicantNickname();
    }

    Optional<TeamApplication> findByIdAndTeamId(Long id, Long teamId);

    List<TeamApplication> findAllByTeamIdAndStatusAndType(
            Long teamId,
            TeamApplication.Status status,
            TeamApplication.Type type
    );

    List<TeamApplication> findAllByUserIdAndTypeOrderByAppliedAtDesc(
            Long userId,
            TeamApplication.Type type
    );

    @Query("""
            select application from TeamApplication application
            where application.userId = :userId and application.type = :type
              and (:cursorAt is null or application.appliedAt < :cursorAt
                   or (application.appliedAt = :cursorAt and application.id < :cursorId))
            order by application.appliedAt desc, application.id desc
            """)
    List<TeamApplication> findHistoryPage(
            @Param("userId") Long userId,
            @Param("type") TeamApplication.Type type,
            @Param("cursorAt") Instant cursorAt,
            @Param("cursorId") Long cursorId,
            Pageable pageable
    );

    long countByUserIdAndTypeAndStatus(
            Long userId,
            TeamApplication.Type type,
            TeamApplication.Status status
    );

    List<TeamApplication> findAllByTeamIdAndTypeOrderByAppliedAtDesc(
            Long teamId,
            TeamApplication.Type type
    );
}
