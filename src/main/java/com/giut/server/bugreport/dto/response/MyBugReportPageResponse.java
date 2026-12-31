package com.giut.server.bugreport.dto.response;

import com.giut.server.bugreport.entity.BugReport;
import org.springframework.data.domain.Page;

import java.util.List;

public record MyBugReportPageResponse(
        List<MyBugReportResponse> reports,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public static MyBugReportPageResponse from(Page<BugReport> reports) {
        return new MyBugReportPageResponse(
                reports.getContent().stream().map(MyBugReportResponse::from).toList(),
                reports.getNumber(),
                reports.getSize(),
                reports.getTotalElements(),
                reports.getTotalPages()
        );
    }
}
