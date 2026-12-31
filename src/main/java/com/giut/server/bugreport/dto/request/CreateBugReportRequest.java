package com.giut.server.bugreport.dto.request;

import com.giut.server.bugreport.entity.BugReport;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "버그 리포트 접수 요청")
public record CreateBugReportRequest(
        @Schema(description = "겪은 문제", example = "채팅방에 들어가면 앱이 꺼져요.")
        @NotBlank(message = "버그 내용은 필수입니다.")
        @Size(max = BugReport.MAX_CONTENT_LENGTH, message = "버그 내용은 1000자 이하여야 합니다.")
        String content,

        @Schema(description = "앱 버전 (선택)", example = "1.2.0", nullable = true)
        @Size(max = BugReport.MAX_APP_VERSION_LENGTH, message = "앱 버전은 50자 이하여야 합니다.")
        String appVersion,

        @Schema(description = "기기와 OS (선택)", example = "iPhone 15, iOS 19.1", nullable = true)
        @Size(max = BugReport.MAX_DEVICE_LENGTH, message = "기기 정보는 100자 이하여야 합니다.")
        String device,

        @Schema(description = "문제가 생긴 화면 (선택)", example = "채팅방", nullable = true)
        @Size(max = BugReport.MAX_SCREEN_LENGTH, message = "화면 이름은 100자 이하여야 합니다.")
        String screen
) {
}
