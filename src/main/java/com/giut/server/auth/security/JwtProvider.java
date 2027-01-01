package com.giut.server.auth.security;

import com.giut.server.auth.entity.LoginSession;
import com.giut.server.auth.exception.InvalidTokenException;
import com.giut.server.user.entity.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.Date;

@Component
@RequiredArgsConstructor
public class JwtProvider {

    private SecretKey key;

    @Value("${jwt.secret}")
    private String secretKey;

    @Value("${jwt.expiration-time}")
    private long accessExpirationTime;

    @Value("${jwt.refresh-expiration-time}")
    private long refreshAccessExpirationTime;

    @PostConstruct
    protected void init() {
        byte[] secretKeyBytes = Decoders.BASE64.decode(secretKey);
        key = Keys.hmacShaKeyFor(secretKeyBytes);
    }

    public String generateAccessToken(User user) {
        return generateAccessToken(user, null);
    }

    public String generateAccessToken(User user, Long sessionId) {
        Date now = new Date();
        Date expiredDate = new Date(now.getTime() + accessExpirationTime);

        return Jwts.builder()
                .subject(String.valueOf(user.getId()))
                .claim("role", user.getRole().name())
                .claim("type", "access")
                .claim("sessionId", sessionId)
                .claim("tokenVersion", user.getTokenVersion())
                .issuedAt(now)
                .expiration(expiredDate)
                .signWith(key)
                .compact();
    }

    /** 로그인 기록이 없는 리프레시 토큰. 갱신할 수 없는 관리자 로그인에만 쓴다. */
    public String generateRefreshToken(User user) {
        return refreshToken(user, new Date(System.currentTimeMillis() + refreshAccessExpirationTime)).compact();
    }

    /** 로그인 기록의 지금 순번에 해당하는 리프레시 토큰. 기록과 함께 만료된다. */
    public String generateRefreshToken(User user, LoginSession session) {
        return refreshToken(user, Date.from(session.getExpiresAt()))
                .claim("sessionId", session.getId())
                .claim("sequence", session.getRefreshSequence())
                .compact();
    }

    private JwtBuilder refreshToken(User user, Date expiration) {
        return Jwts.builder()
                .subject(String.valueOf(user.getId()))
                .claim("role", user.getRole().name())
                .claim("type", "refresh")
                .claim("tokenVersion", user.getTokenVersion())
                .issuedAt(new Date())
                .expiration(expiration)
                .signWith(key);
    }

    /** 로그인 기록이 없는 토큰(관리자, 로그인을 기록하기 전에 발급한 토큰)은 거절한다. */
    public RefreshTokenClaims readRefreshToken(String token) {
        try {
            Claims claims = parseClaims(token);
            Long sessionId = claims.get("sessionId", Long.class);
            Long sequence = claims.get("sequence", Long.class);
            if (!"refresh".equals(claims.get("type", String.class)) || claims.getExpiration() == null
                    || sessionId == null || sequence == null) {
                throw new InvalidTokenException("유효하지 않은 리프레시 토큰입니다.");
            }
            return new RefreshTokenClaims(
                    Long.parseLong(claims.getSubject()), getTokenVersion(claims), sessionId, sequence);
        } catch (JwtException | IllegalArgumentException e) {
            throw new InvalidTokenException("유효하지 않은 리프레시 토큰입니다.");
        }
    }

    public Authentication getAuthentication(String token) {
        Claims claims = parseClaims(token);
        String memberName = claims.getSubject();
        String role = claims.get("role", String.class);

        UserDetails userDetails = org.springframework.security.core.userdetails.User.builder()
                .username(memberName)
                .password("")
                .authorities("ROLE_" + (role == null ? User.Role.STUDENT.name() : role))
                .build();

        var authentication = new UsernamePasswordAuthenticationToken(
                userDetails,
                "",
                userDetails.getAuthorities()
        );
        authentication.setDetails(new AccessSession(claims.get("sessionId", Long.class), getTokenVersion(claims)));
        return authentication;
    }

    public static AccessSession accessSession(Authentication authentication) {
        return (AccessSession) authentication.getDetails();
    }

    public record AccessSession(Long id, long tokenVersion) {
    }

    public boolean validateToken(String token) {
        try {
            Jwts.parser()
                    .verifyWith(key)
                    .build()
                    .parseSignedClaims(token);

            return true;
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }

    public Long getExpirationTime(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload()
                .getExpiration()
                .getTime();
    }

    public String getMemberName(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload()
                .getSubject();
    }

    public String getMemberId(String token) {
        return parseClaims(token)
                .getSubject();
    }

    public Long getUserIdAsLong(String token) {
        return Long.valueOf(getMemberId(token));
    }

    public String getLoginId(String token) {
        return parseClaims(token)
                .get("loginId", String.class);
    }

    public String getTokenType(String token) {
        return parseClaims(token)
                .get("type", String.class);
    }

    /** 클레임이 없는(이 필드 도입 이전에 발급된) 토큰은 버전 0으로 간주해 호환성을 유지한다. */
    public long getTokenVersion(String token) {
        return getTokenVersion(parseClaims(token));
    }

    private long getTokenVersion(Claims claims) {
        Long tokenVersion = claims.get("tokenVersion", Long.class);
        return tokenVersion == null ? 0L : tokenVersion;
    }

    public String getRole(String token) {
        String role = parseClaims(token)
                .get("role", String.class);

        return role == null ? User.Role.STUDENT.name() : role;
    }

    private Claims parseClaims(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public record RefreshTokenClaims(long userId, long tokenVersion, long sessionId, long sequence) {
    }
}
