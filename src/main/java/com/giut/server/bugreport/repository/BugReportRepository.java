package com.giut.server.bugreport.repository;

import com.giut.server.bugreport.entity.BugReport;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BugReportRepository extends JpaRepository<BugReport, Long> {
}
