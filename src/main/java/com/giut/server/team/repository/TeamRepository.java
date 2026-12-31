package com.giut.server.team.repository;

import com.giut.server.team.entity.Team;
import com.giut.server.competition.entity.Competition;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface TeamRepository extends JpaRepository<Team, Long> {

    @EntityGraph(attributePaths = {"collaborationTools", "competition"})
    Optional<Team> findWithCollaborationToolsById(Long id);

    @EntityGraph(attributePaths = "competition")
    Optional<Team> findWithCompetitionById(Long id);

    List<Team> findAllByCompetition_IdOrderByIdDesc(Long competitionId);

    @Query("""
            select team.competition.id as competitionId, count(team.id) as teamCount
            from Team team
            where team.competition.id in :competitionIds
            group by team.competition.id
            """)
    List<CompetitionTeamCount> countByCompetitionIds(@Param("competitionIds") Collection<Long> competitionIds);

    interface CompetitionTeamCount {
        Long getCompetitionId();

        long getTeamCount();
    }

    List<Team> findAllByLeader_Id(Long leaderUserId);

    boolean existsByLeader_IdAndStatusNot(Long leaderUserId, Team.Status excludedStatus);

    @Query("""
            select team
            from Team team
            join fetch team.competition
            where team.id in :teamIds and team.status <> :excludedStatus
            order by team.id desc
            """)
    List<Team> findAllByIdsExcludingStatusOrderByIdDesc(
            @Param("teamIds") Collection<Long> teamIds,
            @Param("excludedStatus") Team.Status excludedStatus
    );

    @Query("""
            select team from Team team
            join fetch team.competition
            where team.id in :teamIds
            """)
    List<Team> findAllWithCompetitionByIdIn(@Param("teamIds") Collection<Long> teamIds);

    boolean existsByCompetition_IdAndLeader_IdAndStatus(
            Long competitionId, Long leaderUserId, Team.Status status);

    Page<Team> findAllByCompetition_IdAndCompetition_PublicationStatusNotAndStatus(
            Long competitionId, Competition.PublicationStatus excludedCompetitionStatus,
            Team.Status status, Pageable pageable);

    @Query("""
            select team.id from Team team
            where team.participationConfirmedAt is null and team.status <> :excludedStatus
              and team.competition.publicationStatus = :competitionStatus
              and team.competition.applicationEndAt >= :from and team.competition.applicationEndAt < :until
            order by team.id
            """)
    List<Long> findUnconfirmedIdsByDeadlineBetween(
            @Param("excludedStatus") Team.Status excludedStatus,
            @Param("competitionStatus") Competition.PublicationStatus competitionStatus,
            @Param("from") Instant from, @Param("until") Instant until);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select team from Team team where team.id = :teamId")
    Optional<Team> findByIdForUpdate(@Param("teamId") Long teamId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select team from Team team
            where team.leader.id = :leaderUserId and team.status <> :excludedStatus
            order by team.id
            """)
    List<Team> findAllByLeaderIdForUpdate(
            @Param("leaderUserId") Long leaderUserId,
            @Param("excludedStatus") Team.Status excludedStatus
    );
}
