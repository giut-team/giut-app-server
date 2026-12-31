package com.giut.server.bugreport.controller;

import com.giut.server.bugreport.dto.request.CreateBugReportRequest;
import com.giut.server.bugreport.dto.response.CreateBugReportResponse;
import com.giut.server.bugreport.dto.response.MyBugReportPageResponse;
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
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Bug Report", description = "사용자 버그 리포트")
@RestController
@RequiredArgsConstructor
@Validated
@RequestMapping("/api/bug-reports")
public class BugReportController {

    private final BugReportService bugReportService;

    @PostMapping
    @Operation(summary = "버그 리포트 접수", description = "앱에서 겪은 문제를 관리자에게 보냅니다. 학교 인증 전에도 보낼 수 있고, 회원마다 24시간에 10건까지 받습니다. 앱 버전·기기·화면은 생략하거나 null로 보낼 수 있습니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "접수 성공"),
            @ApiResponse(responseCode = "400", description = "내용이 없거나 너무 긴 값"),
            @ApiResponse(responseCode = "401", description = "로그인 필요"),
            @ApiResponse(responseCode = "403", description = "비활성 사용자"),
            @ApiResponse(responseCode = "429", description = "24시간에 10건 초과. Retry-After 헤더에 다시 보낼 수 있을 때까지 남은 초를 담습니다.")
    })
    public ResponseEntity<CreateBugReportResponse> submit(
            @Valid @RequestBody CreateBugReportRequest request,
            Authentication authentication
    ) {
        Long reporterUserId = Long.valueOf(authentication.getName());
        return ResponseEntity.status(HttpStatus.CREATED).body(bugReportService.submit(reporterUserId, request));
    }

    @GetMapping("/me")
    @Operation(summary = "내 버그 리포트 목록 조회", description = "내가 보낸 버그 리포트를 처리 상태, 관리자 답변과 함께 최신순으로 조회합니다. 학교 인증 전에도 조회할 수 있습니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공", content = @Content(mediaType = "application/json", schema = @Schema(implementation = MyBugReportPageResponse.class), examples = @ExampleObject(value = SwaggerExamples.MY_BUG_REPORT_LIST))),
            @ApiResponse(responseCode = "400", description = "잘못된 page 또는 size"),
            @ApiResponse(responseCode = "401", description = "로그인 필요"),
            @ApiResponse(responseCode = "403", description = "비활성 사용자")
    })
    public ResponseEntity<MyBugReportPageResponse> getMyReports(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            Authentication authentication
    ) {
        Long reporterUserId = Long.valueOf(authentication.getName());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(bugReportService.getMyReports(reporterUserId, page, size));
    }
}
