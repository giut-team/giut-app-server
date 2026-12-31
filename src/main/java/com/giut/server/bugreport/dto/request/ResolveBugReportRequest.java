package com.giut.server.bugreport.dto.request;

import com.giut.server.bugreport.entity.BugReport;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

@Schema(description = "버그 리포트 완료 요청")
public record ResolveBugReportRequest(
        @Schema(description = "바꿀 상태. RECEIVED로 되돌릴 수 없습니다.", example = "RESOLVED", allowableValues = "RESOLVED")
        @NotNull(message = "바꿀 상태는 필수입니다.")
        BugReport.Status status
) {
}
