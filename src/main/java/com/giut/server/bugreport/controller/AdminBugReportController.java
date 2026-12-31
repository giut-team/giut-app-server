package com.giut.server.bugreport.controller;

import com.giut.server.bugreport.dto.response.AdminBugReportPageResponse;
import com.giut.server.bugreport.entity.BugReport;
import com.giut.server.bugreport.service.BugReportService;
import com.giut.server.global.swagger.SwaggerExamples;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Admin Bug Report", description = "관리자 버그 리포트 처리")
@RestController
@RequiredArgsConstructor
@Validated
@RequestMapping("/api/admin/bug-reports")
public class AdminBugReportController {

    private final BugReportService bugReportService;

    @GetMapping
    @Operation(summary = "버그 리포트 목록 조회", description = "처리 상태로 필터링하고 최신순으로 조회합니다. status를 생략하면 전체를 조회합니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공", content = @Content(mediaType = "application/json", schema = @Schema(implementation = AdminBugReportPageResponse.class), examples = @ExampleObject(value = SwaggerExamples.ADMIN_BUG_REPORT_LIST))),
            @ApiResponse(responseCode = "400", description = "잘못된 status, page 또는 size"),
            @ApiResponse(responseCode = "401", description = "로그인 필요"),
            @ApiResponse(responseCode = "403", description = "관리자 권한 없음")
    })
    public ResponseEntity<AdminBugReportPageResponse> getReports(
            @RequestParam(required = false) BugReport.Status status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            Authentication authentication
    ) {
        Long adminUserId = Long.valueOf(authentication.getName());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(bugReportService.getReports(adminUserId, status, page, size));
    }
}
