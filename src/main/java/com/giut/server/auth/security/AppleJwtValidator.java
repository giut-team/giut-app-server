package com.giut.server.auth.security;

import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKMatcher;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.RateLimitReachedException;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.SignedJWT;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
public class AppleJwtValidator {
    @Value("${apple.client-id}")
    private String appleClientId;

    private final JWKSource<SecurityContext> appleJwkSource;

    public AppleJwtValidator(JWKSource<SecurityContext> appleJwkSource) {
        this.appleJwkSource = appleJwkSource;
    }

    public Map<String, Object> validateAndGetClaims(String identityToken) throws Exception {
        return validateAndGetClaims(identityToken, null);
    }

    public Map<String, Object> validateAndGetClaims(String identityToken, String expectedNonce) throws Exception {
        SignedJWT signedJWT = SignedJWT.parse(identityToken);

        if (!verifySignature(signedJWT)) {
            throw new IllegalArgumentException("Invalid JWT signature");
        }

        Map<String, Object> claims = signedJWT.getJWTClaimsSet().getClaims();

        validateAudience(claims);
        validateExpiration(signedJWT);
        validateIssuer(claims);
        validateNonce(claims, expectedNonce);

        return claims;
    }

    private void validateAudience(Map<String, Object> claims) {
        Object audClaim = claims.get("aud");
        boolean valid = false;

        if (audClaim instanceof String) {
            valid = appleClientId.equals(audClaim);
        } else if (audClaim instanceof List) {
            valid = ((List<?>) audClaim).contains(appleClientId);
        }

        if (!valid) {
            throw new IllegalArgumentException("Invalid audience: " + audClaim);
        }
    }

    private void validateExpiration(SignedJWT signedJWT) throws Exception {
        Date exp = signedJWT.getJWTClaimsSet().getExpirationTime();
        if (exp == null || exp.before(new Date())) {
            throw new IllegalArgumentException("Token expired");
        }
    }

    private void validateIssuer(Map<String, Object> claims) {
        String issuer = (String) claims.get("iss");
        if (!"https://appleid.apple.com".equals(issuer)) {
            throw new IllegalArgumentException("Invalid issuer: " + issuer);
        }
    }

    private void validateNonce(Map<String, Object> claims, String expectedNonce) {
        if (expectedNonce == null) {
            return;
        }

        Object nonce = claims.get("nonce");
        if (!(nonce instanceof String) || !expectedNonce.equals(nonce)) {
            throw new IllegalArgumentException("Invalid nonce");
        }
    }

    private boolean verifySignature(SignedJWT signedJWT) throws Exception {
        List<JWK> keys = findApplePublicKeys(signedJWT.getHeader().getKeyID());
        if (keys.isEmpty()) {
            throw new IllegalArgumentException("Public key not found for kid");
        }

        RSAKey rsaKey = keys.getFirst().toRSAKey();
        JWSVerifier verifier = new RSASSAVerifier(rsaKey);

        return signedJWT.verify(verifier);
    }

    /** 30초 안에 이미 다시 받아 본 뒤라 다시 받기가 막혔다면, Apple에도 그 kid가 없다고 보고 서명 오류(401)로 처리한다. */
    private List<JWK> findApplePublicKeys(String keyId) throws KeySourceException {
        if (keyId == null) {
            return List.of();
        }
        try {
            return appleJwkSource.get(new JWKSelector(new JWKMatcher.Builder().keyID(keyId).build()), null);
        } catch (RateLimitReachedException e) {
            return List.of();
        }
    }

    public String extractAppleUserId(Map<String, Object> claims) {
        return (String) claims.get("sub");
    }

    public String extractEmail(Map<String, Object> claims) {
        return (String) claims.get("email");
    }
}
