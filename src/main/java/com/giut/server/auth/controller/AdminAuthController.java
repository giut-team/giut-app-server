package com.giut.server.auth.controller;

import com.giut.server.auth.dto.request.LoginRequest;
import com.giut.server.auth.dto.request.SignUpRequest;
import com.giut.server.auth.dto.response.LoginResponse;
import com.giut.server.auth.dto.response.SignUpResponse;
import com.giut.server.auth.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Admin Auth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/auth")
public class AdminAuthController {

    private final AuthService authService;

    @PostMapping("/signup")
    @Operation(summary = "관리자 계정 생성", description = "현재 활성 관리자만 새 관리자 계정을 생성할 수 있습니다. 공개 회원가입 및 최초 관리자 생성 용도로는 사용할 수 없습니다.")
    public ResponseEntity<SignUpResponse> signUp(
            Authentication authentication,
            @Valid @RequestBody SignUpRequest request) {
        Long adminUserId = Long.valueOf(authentication.getName());
        return ResponseEntity.ok(authService.signUp(adminUserId, request));
    }

    @PostMapping("/login")
    @Operation(summary = "관리자 전용 로그인", description = "활성 상태의 관리자 계정으로 로그인합니다. 정지·삭제된 계정은 로그인할 수 없습니다. "
            + "최근 30분 동안 같은 IP에서 한 이메일로 5회, 이메일과 관계없이 모두 20회 실패하면 30분간 429를 반환합니다. "
            + "차단 중 재요청해도 차단 시간은 연장되지 않으며, 서버 재시작 시 제한 기록은 초기화됩니다.")
    @ApiResponse(responseCode = "200", description = "관리자 로그인 성공")
    @ApiResponse(responseCode = "429", description = "로그인 실패 횟수 초과: Retry-After 초 후 재요청 가능",
            headers = @Header(name = "Retry-After", description = "차단 해제까지 남은 초",
                    schema = @Schema(type = "integer", example = "1800")))
    public ResponseEntity<LoginResponse> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(authService.login(request, clientIp(httpRequest)));
    }

    /**
     * nginx 뒤에서는 연결한 상대가 항상 nginx라서, nginx가 실제 접속 IP로 덮어쓰는 X-Real-IP를 읽는다.
     * X-Forwarded-For는 요청을 보낸 쪽이 앞부분을 지어낼 수 있어 쓰지 않는다.
     */
    private static String clientIp(HttpServletRequest request) {
        String realIp = request.getHeader("X-Real-IP");
        return realIp == null || realIp.isBlank() ? request.getRemoteAddr() : realIp;
    }
}
