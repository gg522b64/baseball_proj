package com.baseball.ticket.auth;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.jwt")
public class JwtProperties {

    private static final int MIN_SECRET_BYTES = 32;

    private final String secret;
    private final String issuer;
    private final Duration accessTokenExpiration;

    public JwtProperties(String secret, String issuer, Duration accessTokenExpiration) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("app.jwt.secret (JWT_SECRET) must not be blank");
        }
        if (secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("app.jwt.secret must be at least 32 bytes for HS256");
        }
        if (accessTokenExpiration == null || accessTokenExpiration.isZero() || accessTokenExpiration.isNegative()) {
            throw new IllegalStateException("app.jwt.access-token-expiration must be positive");
        }
        this.secret = secret;
        this.issuer = (issuer == null || issuer.isBlank()) ? "baseball-ticket" : issuer;
        this.accessTokenExpiration = accessTokenExpiration;
    }

    public String getSecret() {
        return secret;
    }

    public String getIssuer() {
        return issuer;
    }

    public Duration getAccessTokenExpiration() {
        return accessTokenExpiration;
    }
}
