package com.giut.server.auth.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.Cookie;
import lombok.AllArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.GenericFilterBean;

import java.io.IOException;
import java.util.Set;

@AllArgsConstructor
public class JwtAuthenticationFilter extends GenericFilterBean {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    private final JwtProvider jwtProvider;

//    public JwtAuthenticationFilter(JwtProvider jwtProvider) {
//        this.jwtProvider = jwtProvider;
//    }

    @Override
    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain filterChain) throws IOException, ServletException {
        String token = resolveToken((HttpServletRequest) servletRequest);

        // type 체크가 없으면 refresh 토큰을 그대로 API 인증에 재사용할 수 있게 된다.
        if (token != null && jwtProvider.validateToken(token) && "access".equals(jwtProvider.getTokenType(token))) {
            Authentication authentication = jwtProvider.getAuthentication(token);
            SecurityContextHolder.getContext().setAuthentication(authentication);
        }

        filterChain.doFilter(servletRequest, servletResponse);
    }

    private String resolveToken(HttpServletRequest request) {
        String bearerToken = request.getHeader("Authorization");

        if(bearerToken != null && bearerToken.startsWith("Bearer ")) {
            return bearerToken.substring(7);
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
            if ("giut_access_token".equals(cookie.getName())) {
                return cookie.getValue();
            }
        }

        return null;
    }
}
