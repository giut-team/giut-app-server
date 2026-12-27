package com.giut.server.team.repository;

import com.giut.server.team.entity.TeamScrap;
import com.giut.server.team.entity.Team;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface TeamScrapRepository extends JpaRepository<TeamScrap, Long> {

    @Query(value = """
            select t from TeamScrap s join s.team t
            join fetch t.competition join fetch t.leader
            where s.user.id = :userId and t.status <> :excludedStatus
            order by s.id desc
            """, countQuery = """
            select count(s.id) from TeamScrap s join s.team t
            where s.user.id = :userId and t.status <> :excludedStatus
            """)
    Page<Team> findMyAvailableTeams(@Param("userId") Long userId,
            @Param("excludedStatus") Team.Status excludedStatus, Pageable pageable);

    long countByUser_Id(Long userId);

    long countByUser_IdAndTeam_StatusNot(Long userId, Team.Status excludedStatus);

    boolean existsByUser_IdAndTeam_Id(Long userId, Long teamId);

    @Query("select scrap.team.id from TeamScrap scrap where scrap.user.id = :userId and scrap.team.id in :teamIds")
    List<Long> findScrappedTeamIds(
            @Param("userId") Long userId,
            @Param("teamIds") Collection<Long> teamIds
    );

    void deleteByUser_IdAndTeam_Id(Long userId, Long teamId);
}
