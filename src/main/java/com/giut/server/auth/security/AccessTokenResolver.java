package com.giut.server.auth.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;

import java.util.Set;

/** 요청에서 액세스 토큰을 꺼내는 단일 정의. 인증 필터들이 항상 같은 토큰을 보도록 모두 이 클래스를 쓴다. */
final class AccessTokenResolver {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final String ACCESS_TOKEN_COOKIE = "giut_access_token";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    private AccessTokenResolver() {
    }

    /** Authorization 헤더를 쿠키보다 먼저 쓴다. 쓸 수 있는 토큰이 없으면 null이다. */
    static String resolve(HttpServletRequest request) {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization != null && authorization.startsWith(BEARER_PREFIX)) {
            return authorization.substring(BEARER_PREFIX.length());
        }

        // 쿠키는 브라우저가 자동으로 보내므로, 출처를 알 수 없는 쓰기 요청의 인증에는 쓰지 않는다.
        // Origin이 있는 요청은 앞단의 CORS 필터가 허용 목록으로 검사한다.
        if (!SAFE_METHODS.contains(request.getMethod()) && request.getHeader(HttpHeaders.ORIGIN) == null) {
            return null;
        }

        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (ACCESS_TOKEN_COOKIE.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }
}
