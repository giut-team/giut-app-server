package com.giut.server.auth.security;

import com.giut.server.user.repository.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** Limits unverified non-admin users while allowing exact public login and verification routes. */
@RequiredArgsConstructor
public class UniversityVerificationAuthorizationFilter extends OncePerRequestFilter {

    private static final String UNIVERSITY_EMAIL_PATH = "/api/members/university-email";
    private static final String UNIVERSITY_VERIFICATION_REQUIRED =
            "학교 이메일 인증 후 이용할 수 있습니다.";

    private final UserRepository userRepository;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!requiresUniversityVerification(request, authentication)) {
            filterChain.doFilter(request, response);
            return;
        }

        Long userId = parseUserId(authentication.getName());
        Object snapshot = request.getAttribute(RequestUserStatus.ATTRIBUTE);
        boolean verified = snapshot instanceof RequestUserStatus user && user.userId().equals(userId)
                ? user.universityVerifiedAt() != null
                : userId != null && userRepository.existsByIdAndUniversityVerifiedAtIsNotNull(userId);
        if (verified) {
            filterChain.doFilter(request, response);
            return;
        }

        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(
                "{\"success\":false,\"message\":\"" + UNIVERSITY_VERIFICATION_REQUIRED + "\",\"code\":403}"
        );
    }

    private boolean requiresUniversityVerification(HttpServletRequest request, Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            return false;
        }
        if (isAdmin(authentication)) {
            return false;
        }
        String path = request.getServletPath();
        String method = request.getMethod();

        // 로그인 없이 쓸 수 있는 경로는 학교 인증도 요구하지 않는다. 남아 있는 학생 토큰이 로그인을 막아서는 안 된다.
        if (PublicRoutes.ALL.matches(request)) {
            return false;
        }

        // 가입 직후·인증 해제된 사용자도 공유 기기에서 세션을 끝낼 수 있어야 한다(토큰 폐기·쿠키 삭제).
        if (HttpMethod.POST.matches(method) && "/api/auth/logout".equals(path)) {
            return false;
        }

        // 학교 이메일이 기존 계정에 쓰여 인증하지 못하는 사용자가 그 계정에 연결하는 경로다.
        if (HttpMethod.POST.matches(method)
                && ("/api/auth/account-link".equals(path) || "/api/auth/account-link/mobile".equals(path))) {
            return false;
        }

        // 인증 메일이 오지 않는 것처럼 학교 인증 단계에서 겪은 버그도 받고, 보낸 사람이 답변을 볼 수 있게 한다.
        if ((HttpMethod.POST.matches(method) && "/api/bug-reports".equals(path))
                || (HttpMethod.GET.matches(method) && "/api/bug-reports/me".equals(path))) {
            return false;
        }

        // 학교 인증을 안 끝낸 사용자도 탈퇴 자체는 막지 않는다.
        if (HttpMethod.DELETE.matches(method) && "/api/users/me".equals(path)) {
            return false;
        }

        if (!path.startsWith("/api/") || HttpMethod.OPTIONS.matches(method)) {
            return false;
        }
        if (HttpMethod.GET.matches(method)
                && (isPublicCompetitionRead(path) || path.matches("/api/profile/shares/[^/]+"))) {
            return false;
        }
        if (HttpMethod.POST.matches(method)
                && ((UNIVERSITY_EMAIL_PATH + "/send").equals(path)
                || (UNIVERSITY_EMAIL_PATH + "/verify").equals(path))) {
            return false;
        }
        return !(HttpMethod.GET.matches(method) && (UNIVERSITY_EMAIL_PATH + "/status").equals(path));
    }

    private boolean isAdmin(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
    }

    private boolean isPublicCompetitionRead(String path) {
        return "/api/competitions".equals(path)
                || "/api/competitions/top5".equals(path)
                || "/api/competitions/closing-soon".equals(path)
                || "/api/competitions/recommended".equals(path)
                || path.matches("/api/competitions/\\d+");
    }

    private Long parseUserId(String userId) {
        try {
            return Long.valueOf(userId);
        } catch (NumberFormatException | NullPointerException exception) {
            return null;
        }
    }
}
