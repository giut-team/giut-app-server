package com.giut.server.bugreport.dto.response;

import com.giut.server.bugreport.entity.BugReport;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

@Schema(description = "내가 보낸 버그 리포트")
public record MyBugReportResponse(
        Long id,
        String content,
        @Schema(nullable = true) String appVersion,
        @Schema(nullable = true) String device,
        @Schema(nullable = true) String screen,
        @Schema(description = "RECEIVED(접수) 또는 RESOLVED(완료)")
        BugReport.Status status,
        @Schema(description = "완료한 시각. 완료 전이면 null", nullable = true)
        Instant resolvedAt,
        @Schema(description = "관리자 답변. 답변 전이면 null", nullable = true)
        String reply,
        @Schema(description = "처음 답변한 시각. 답변 전이면 null", nullable = true)
        Instant repliedAt,
        Instant createdAt
) {
    public static MyBugReportResponse from(BugReport report) {
        return new MyBugReportResponse(
                report.getId(),
                report.getContent(),
                report.getAppVersion(),
                report.getDevice(),
                report.getScreen(),
                report.getStatus(),
                report.getResolvedAt(),
                report.getReply(),
                report.getRepliedAt(),
                report.getCreatedAt()
        );
    }
}
