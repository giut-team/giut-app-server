package com.giut.server.bugreport.dto.response;

import com.giut.server.bugreport.entity.BugReport;

import java.time.Instant;

public record CreateBugReportResponse(
        Long id,
        BugReport.Status status,
        Instant createdAt
) {
    public static CreateBugReportResponse from(BugReport report) {
        return new CreateBugReportResponse(report.getId(), report.getStatus(), report.getCreatedAt());
    }
}
