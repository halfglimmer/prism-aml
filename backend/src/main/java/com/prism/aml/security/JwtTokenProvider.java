package com.prism.aml.security;

import com.prism.aml.config.SecurityProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

@Component
public class JwtTokenProvider {

    private static final String ISSUER = "prism-aml";
    private static final String TOKEN_USE = "token_use";
    private static final String VERSION = "ver";

    private final SecretKey key;
    private final JwtParser parser;
    private final Duration accessTtl;
    private final Duration refreshTtl;

    public JwtTokenProvider(SecurityProperties properties) {
        SecurityProperties.Jwt jwt = properties.jwt();
        byte[] secret;
        try {
            secret = Base64.getDecoder().decode(jwt.secret());
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("PRISM_JWT_SECRET 必须为 Base64 编码");
        }
        if (secret.length < 32) {
            throw new IllegalStateException("PRISM_JWT_SECRET 解码后至少需要 32 字节");
        }
        key = new SecretKeySpec(secret, "HmacSHA256");
        parser = Jwts.parser().verifyWith(key).requireIssuer(ISSUER).build();
        accessTtl = jwt.accessTtl();
        refreshTtl = jwt.refreshTtl();
        if (accessTtl.toSeconds() < 1 || refreshTtl.compareTo(accessTtl) <= 0) {
            throw new IllegalStateException("JWT 访问令牌有效期至少为 1 秒，刷新令牌有效期须更长");
        }
    }

    public String issueAccessToken(RbacPrincipal user) {
        return issue(user, "access", accessTtl);
    }

    public String issueRefreshToken(RbacPrincipal user) {
        return issue(user, "refresh", refreshTtl);
    }

    public long accessExpiresInSeconds() {
        return accessTtl.toSeconds();
    }

    public VerifiedToken verifyAccessToken(String token) {
        return verify(token, "access");
    }

    public VerifiedToken verifyRefreshToken(String token) {
        return verify(token, "refresh");
    }

    private String issue(RbacPrincipal user, String tokenUse, Duration ttl) {
        Instant issuedAt = Instant.now();
        return Jwts.builder()
                .issuer(ISSUER)
                .subject(Long.toString(user.profile().userId()))
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(issuedAt))
                .expiration(Date.from(issuedAt.plus(ttl)))
                .claim(TOKEN_USE, tokenUse)
                .claim(VERSION, user.tokenVersion())
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    private VerifiedToken verify(String token, String tokenUse) {
        try {
            Jws<Claims> signed = parser.parseSignedClaims(token);
            Claims claims = signed.getPayload();
            Long version = claims.get(VERSION, Long.class);
            long userId = Long.parseLong(claims.getSubject());
            if (Jwts.SIG.HS256.getId().equals(signed.getHeader().getAlgorithm())
                    && userId > 0 && version != null && version >= 0 && claims.getExpiration() != null
                    && tokenUse.equals(claims.get(TOKEN_USE, String.class))) {
                return new VerifiedToken(userId, version);
            }
        } catch (JwtException | IllegalArgumentException exception) {
            throw new BadCredentialsException("无效或过期的令牌", exception);
        }
        throw new BadCredentialsException("无效或过期的令牌");
    }

    public record VerifiedToken(long userId, long version) {
    }
}
