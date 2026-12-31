package com.giut.server.bugreport.dto.response;

import com.giut.server.bugreport.entity.BugReport;
import org.springframework.data.domain.Page;

import java.util.List;

public record AdminBugReportPageResponse(
        List<AdminBugReportResponse> reports,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public static AdminBugReportPageResponse from(Page<BugReport> reports) {
        return new AdminBugReportPageResponse(
                reports.getContent().stream().map(AdminBugReportResponse::from).toList(),
                reports.getNumber(),
                reports.getSize(),
                reports.getTotalElements(),
                reports.getTotalPages()
        );
    }
}
