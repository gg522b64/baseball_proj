package com.baseball.ticket.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import com.baseball.ticket.common.exception.BusinessException;
import com.baseball.ticket.common.exception.ErrorCode;
import com.baseball.ticket.user.UserRole;

import org.junit.jupiter.api.Test;

class JwtTokenProviderTest {

    private static final String SECRET = "test-jwt-secret-key-with-more-than-32-bytes-length";
    private static final String OTHER_SECRET = "another-jwt-secret-key-with-more-than-32-bytes-len";

    @Test
    void generatesAndValidatesAccessToken() {
        Instant fixedNow = Instant.parse("2026-12-11T09:00:00Z");
        JwtProperties properties = new JwtProperties(SECRET, "baseball-ticket", Duration.ofMinutes(30));
        JwtTokenProvider provider = new JwtTokenProvider(properties, Clock.fixed(fixedNow, ZoneOffset.UTC));

        String token = provider.generateAccessToken(42L, "user@example.com", UserRole.USER);
        AuthenticatedUser parsed = provider.parseAndValidate(token);

        assertThat(parsed.userId()).isEqualTo(42L);
        assertThat(parsed.email()).isEqualTo("user@example.com");
        assertThat(parsed.role()).isEqualTo(UserRole.USER);
        assertThat(provider.getAccessTokenExpirationSeconds()).isEqualTo(1800L);
    }

    @Test
    void rejectsExpiredToken() {
        Instant issuedAt = Instant.parse("2026-12-11T09:00:00Z");
        JwtProperties properties = new JwtProperties(SECRET, "baseball-ticket", Duration.ofMinutes(30));
        JwtTokenProvider issuerProvider = new JwtTokenProvider(properties, Clock.fixed(issuedAt, ZoneOffset.UTC));
        String token = issuerProvider.generateAccessToken(1L, "user@example.com", UserRole.USER);

        JwtTokenProvider verifierProvider = new JwtTokenProvider(
                properties,
                Clock.fixed(issuedAt.plus(Duration.ofMinutes(30)), ZoneOffset.UTC)
        );

        assertThatThrownBy(() -> verifierProvider.parseAndValidate(token))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_TOKEN);
    }

    @Test
    void rejectsTokenSignedWithDifferentSecret() {
        JwtProperties issuerProps = new JwtProperties(SECRET, "baseball-ticket", Duration.ofMinutes(30));
        JwtProperties verifierProps = new JwtProperties(OTHER_SECRET, "baseball-ticket", Duration.ofMinutes(30));

        String token = new JwtTokenProvider(issuerProps).generateAccessToken(1L, "user@example.com", UserRole.ADMIN);
        JwtTokenProvider verifier = new JwtTokenProvider(verifierProps);

        assertThatThrownBy(() -> verifier.parseAndValidate(token))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_TOKEN);
    }

    @Test
    void rejectsMalformedToken() {
        JwtProperties properties = new JwtProperties(SECRET, "baseball-ticket", Duration.ofMinutes(30));
        JwtTokenProvider provider = new JwtTokenProvider(properties);

        assertThatThrownBy(() -> provider.parseAndValidate("not.a.valid-jwt"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_TOKEN);
    }

    @Test
    void rejectsShortOrBlankSecret() {
        assertThatThrownBy(() -> new JwtProperties(" ", "baseball-ticket", Duration.ofMinutes(30)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtProperties("too-short-secret", "baseball-ticket", Duration.ofMinutes(30)))
                .isInstanceOf(IllegalStateException.class);
    }
}
