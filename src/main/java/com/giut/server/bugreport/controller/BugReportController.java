package com.giut.server.bugreport.controller;

import com.giut.server.bugreport.dto.request.CreateBugReportRequest;
import com.giut.server.bugreport.dto.response.CreateBugReportResponse;
import com.giut.server.bugreport.service.BugReportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Bug Report", description = "사용자 버그 리포트")
@RestController
@RequiredArgsConstructor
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
}
