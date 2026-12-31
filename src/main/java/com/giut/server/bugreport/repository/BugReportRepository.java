package com.giut.server.bugreport.repository;

import com.giut.server.bugreport.entity.BugReport;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface BugReportRepository extends JpaRepository<BugReport, Long> {

    @Query("""
            select r.createdAt from BugReport r
            where r.reporter.id = :reporterUserId and r.createdAt > :after
            order by r.createdAt
            """)
    List<Instant> findSubmittedTimes(@Param("reporterUserId") Long reporterUserId, @Param("after") Instant after);
}
