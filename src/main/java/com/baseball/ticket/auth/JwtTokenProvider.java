package com.baseball.ticket.auth;

import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;

import com.baseball.ticket.common.exception.BusinessException;
import com.baseball.ticket.common.exception.ErrorCode;
import com.baseball.ticket.user.UserRole;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class JwtTokenProvider {

    private static final String CLAIM_EMAIL = "email";
    private static final String CLAIM_ROLE = "role";

    private final JwtProperties properties;
    private final byte[] secretBytes;
    private final Clock clock;

    @Autowired
    public JwtTokenProvider(JwtProperties properties) {
        this(properties, Clock.systemUTC());
    }

    JwtTokenProvider(JwtProperties properties, Clock clock) {
        this.properties = properties;
        this.secretBytes = properties.getSecret().getBytes(StandardCharsets.UTF_8);
        this.clock = clock;
    }

    public String generateAccessToken(Long userId, String email, UserRole role) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(properties.getAccessTokenExpiration());

        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(String.valueOf(userId))
                .issuer(properties.getIssuer())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(expiresAt))
                .claim(CLAIM_EMAIL, email)
                .claim(CLAIM_ROLE, role.name())
                .build();

        SignedJWT signedJwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        try {
            signedJwt.sign(new MACSigner(secretBytes));
            return signedJwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("Failed to sign JWT", e);
        }
    }

    public AuthenticatedUser parseAndValidate(String token) {
        if (token == null || token.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_TOKEN);
        }
        try {
            SignedJWT signedJwt = SignedJWT.parse(token);
            if (!JWSAlgorithm.HS256.equals(signedJwt.getHeader().getAlgorithm())) {
                throw new BusinessException(ErrorCode.INVALID_TOKEN);
            }
            if (!signedJwt.verify(new MACVerifier(secretBytes))) {
                throw new BusinessException(ErrorCode.INVALID_TOKEN);
            }

            JWTClaimsSet claims = signedJwt.getJWTClaimsSet();
            Date expirationTime = claims.getExpirationTime();
            if (expirationTime == null || !expirationTime.toInstant().isAfter(clock.instant())) {
                throw new BusinessException(ErrorCode.INVALID_TOKEN);
            }
            if (!properties.getIssuer().equals(claims.getIssuer())) {
                throw new BusinessException(ErrorCode.INVALID_TOKEN);
            }

            String subject = claims.getSubject();
            String email = claims.getStringClaim(CLAIM_EMAIL);
            String roleName = claims.getStringClaim(CLAIM_ROLE);
            if (subject == null || email == null || email.isBlank() || roleName == null) {
                throw new BusinessException(ErrorCode.INVALID_TOKEN);
            }

            Long userId = Long.parseLong(subject);
            UserRole role = UserRole.valueOf(roleName);
            return new AuthenticatedUser(userId, email, role);
        } catch (BusinessException e) {
            throw e;
        } catch (ParseException | JOSEException | IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.INVALID_TOKEN);
        }
    }

    public long getAccessTokenExpirationSeconds() {
        return properties.getAccessTokenExpiration().toSeconds();
    }
}
