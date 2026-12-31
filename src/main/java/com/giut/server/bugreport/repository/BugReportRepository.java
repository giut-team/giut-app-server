package com.giut.server.bugreport.repository;

import com.giut.server.bugreport.entity.BugReport;
import com.giut.server.user.entity.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface BugReportRepository extends JpaRepository<BugReport, Long> {

    @Query("""
            select r.createdAt from BugReport r
            where r.reporter.id = :reporterUserId and r.createdAt > :after
            order by r.createdAt
            """)
    List<Instant> findSubmittedTimes(@Param("reporterUserId") Long reporterUserId, @Param("after") Instant after);

    Page<BugReport> findAllByReporter_Id(Long reporterUserId, Pageable pageable);

    /** {@code User.profile}은 회원을 읽을 때마다 따로 조회되므로 함께 읽는다. */
    @Override
    @EntityGraph(attributePaths = "reporter.profile")
    Page<BugReport> findAll(Pageable pageable);

    /** {@link #findAll(Pageable)}처럼 작성자와 프로필을 함께 읽는다. */
    @EntityGraph(attributePaths = "reporter.profile")
    Page<BugReport> findAllByStatus(BugReport.Status status, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from BugReport r where r.id = :reportId")
    Optional<BugReport> findByIdForUpdate(@Param("reportId") Long reportId);

    @Modifying
    @Query("update BugReport r set r.reporter = :to where r.reporter = :from")
    void moveAll(@Param("from") User from, @Param("to") User to);
}
