package com.giut.server.auth.controller;

import com.giut.server.auth.security.JwtProvider;
import com.giut.server.auth.dto.request.RefreshTokenRequest;
import com.giut.server.auth.dto.response.LoginResponse;
import com.giut.server.auth.dto.response.RefreshTokenResponse;
import com.giut.server.auth.service.AccountLinkService;
import com.giut.server.auth.service.AuthService;
import com.giut.server.auth.service.OAuthCookieService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Auth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final AccountLinkService accountLinkService;
    private final OAuthCookieService oAuthCookieService;

    @PostMapping(path = "/refresh", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "모바일 토큰 갱신", description = "카카오·Apple로 가입한 학생 회원의 리프레시 토큰으로 기웃 액세스 토큰과 리프레시 토큰을 새로 발급합니다. "
            + "앱은 저장한 리프레시 토큰을 응답의 refreshToken으로 바꿔야 합니다. "
            + "응답을 받지 못했으면 바로 전 리프레시 토큰을 5분 안에 다시 보낼 수 있습니다. 그 뒤에 보내면 이 기기의 로그인이 끊깁니다.")
    @ApiResponse(responseCode = "401", description = "유효하지 않거나 만료·폐기된 리프레시 토큰, 이미 쓴 리프레시 토큰. 다시 로그인해야 함")
    public ResponseEntity<RefreshTokenResponse> refresh(@Valid @RequestBody RefreshTokenRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(authService.refresh(request.refreshToken()));
    }

    @PostMapping("/account-link")
    @Operation(summary = "웹 계정 연결", description = "학교 이메일 인증번호 확인이 accountLink가 있는 409로 끝난 뒤 5분 안에 호출합니다. "
            + "지금 로그인한 카카오·Apple을 기존 계정으로 옮기고, 비어 있는 지금 계정은 삭제한 뒤 기존 계정의 로그인 쿠키를 발급합니다.")
    @ApiResponse(responseCode = "204", description = "연결 완료. 로그인 쿠키가 기존 계정의 것으로 바뀜")
    @ApiResponse(responseCode = "400", description = "인증번호를 확인한 내역이 없거나 5분이 지남")
    @ApiResponse(responseCode = "409", description = "그 사이 두 계정의 상태가 바뀌어 연결할 수 없음")
    @SecurityRequirement(name = "JWT")
    public ResponseEntity<Void> linkAccount(Authentication authentication, HttpServletResponse response) {
        oAuthCookieService.writeLoginCookies(response, accountLinkService.link(Long.valueOf(authentication.getName())));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/account-link/mobile")
    @Operation(summary = "모바일 계정 연결", description = "웹 계정 연결과 같고, 기존 계정의 토큰을 JSON으로 반환합니다. 앱은 저장한 토큰을 이 값으로 바꿔야 합니다.")
    @ApiResponse(responseCode = "200", description = "연결 완료. 기존 계정의 토큰")
    @ApiResponse(responseCode = "400", description = "인증번호를 확인한 내역이 없거나 5분이 지남")
    @ApiResponse(responseCode = "409", description = "그 사이 두 계정의 상태가 바뀌어 연결할 수 없음")
    @SecurityRequirement(name = "JWT")
    public ResponseEntity<LoginResponse> linkAccountMobile(Authentication authentication) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(accountLinkService.link(Long.valueOf(authentication.getName())));
    }

    @PostMapping("/logout")
    @Operation(summary = "로그아웃", description = "현재 로그인된 사용자(일반 회원·관리자 공통)의 모든 발급된 토큰을 서버에서 무효화하고 로그인 쿠키를 지웁니다. 다른 기기·브라우저에 남아 있는 토큰도 함께 무효화됩니다. installationId를 보내면 해당 본인 기기의 푸시 등록도 해제합니다. 생략하면 현재 로그인에 연결된 기기를 해제합니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponse(responseCode = "204", description = "로그아웃 성공")
    public ResponseEntity<Void> logout(Authentication authentication, HttpServletResponse response,
                                       @RequestBody(required = false) LogoutRequest request) {
        Long userId = Long.valueOf(authentication.getName());
        authService.logout(userId, request == null ? null : request.installationId(),
                JwtProvider.accessSessionId(authentication));
        oAuthCookieService.clearLoginCookies(response);
        return ResponseEntity.noContent().build();
    }
    public record LogoutRequest(String installationId) {}
}
