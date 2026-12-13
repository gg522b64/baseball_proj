package com.baseball.ticket.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import com.baseball.ticket.auth.dto.LoginRequest;
import com.baseball.ticket.auth.dto.MeResponse;
import com.baseball.ticket.auth.dto.SignupRequest;
import com.baseball.ticket.auth.dto.SignupResponse;
import com.baseball.ticket.auth.dto.TokenResponse;
import com.baseball.ticket.common.exception.ErrorResponse;
import com.baseball.ticket.support.IntegrationTestContainers;
import com.baseball.ticket.user.User;
import com.baseball.ticket.user.UserRepository;
import com.baseball.ticket.user.UserRole;
import com.redis.testcontainers.RedisContainer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.admin.seed.enabled=true",
                "app.admin.seed.email=admin-seed@example.com",
                "app.admin.seed.password=AdminSeedPass123!"
        }
)
@Testcontainers(disabledWithoutDocker = true)
class AuthIntegrationIT {

    @Container
    static final PostgreSQLContainer POSTGRES = IntegrationTestContainers.postgres();

    @Container
    static final RedisContainer REDIS = IntegrationTestContainers.redis();

    @Container
    static final KafkaContainer KAFKA = IntegrationTestContainers.kafka();

    @LocalServerPort
    private int port;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private AdminAccountInitializer adminAccountInitializer;

    private RestClient client;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        IntegrationTestContainers.register(registry, POSTGRES, REDIS, KAFKA);
    }

    @BeforeEach
    void setUp() {
        this.client = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .build();
    }

    @Test
    void signupHashesPasswordAndPreventsDuplicateEmail() {
        SignupResponse created = client.post()
                .uri("/api/v1/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new SignupRequest("UserOne@Example.com", "Password123!"))
                .retrieve()
                .body(SignupResponse.class);

        assertThat(created).isNotNull();
        assertThat(created.id()).isNotNull();
        assertThat(created.email()).isEqualTo("userone@example.com");
        assertThat(created.role()).isEqualTo(UserRole.USER);

        User stored = userRepository.findByEmail("userone@example.com").orElseThrow();
        assertThat(stored.getPasswordHash()).isNotEqualTo("Password123!");
        assertThat(passwordEncoder.matches("Password123!", stored.getPasswordHash())).isTrue();

        try {
            client.post()
                    .uri("/api/v1/auth/signup")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new SignupRequest("USERONE@example.com", "AnotherPass123!"))
                    .retrieve()
                    .toBodilessEntity();
            throw new AssertionError("Expected 409 Conflict");
        } catch (HttpClientErrorException ex) {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            ErrorResponse error = ex.getResponseBodyAs(ErrorResponse.class);
            assertThat(error).isNotNull();
            assertThat(error.code()).isEqualTo("DUPLICATE_EMAIL");
        }
    }

    @Test
    void loginSucceedsAndFailsWithInvalidCredentials() {
        client.post()
                .uri("/api/v1/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new SignupRequest("login-user@example.com", "LoginPass123!"))
                .retrieve()
                .toBodilessEntity();

        TokenResponse token = client.post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest("login-user@example.com", "LoginPass123!"))
                .retrieve()
                .body(TokenResponse.class);

        assertThat(token).isNotNull();
        assertThat(token.tokenType()).isEqualTo("Bearer");
        assertThat(token.accessToken()).isNotBlank();
        assertThat(token.expiresIn()).isEqualTo(1800L);

        // Wrong password
        try {
            client.post()
                    .uri("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new LoginRequest("login-user@example.com", "WrongPass123!"))
                    .retrieve()
                    .toBodilessEntity();
            throw new AssertionError("Expected 401 Unauthorized");
        } catch (HttpClientErrorException ex) {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(ex.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("INVALID_CREDENTIALS");
        }

        // Non-existent user
        try {
            client.post()
                    .uri("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new LoginRequest("nobody@example.com", "LoginPass123!"))
                    .retrieve()
                    .toBodilessEntity();
            throw new AssertionError("Expected 401 Unauthorized");
        } catch (HttpClientErrorException ex) {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(ex.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("INVALID_CREDENTIALS");
        }
    }

    @Test
    void blocksUnauthenticatedAndInvalidJwtAndEnforcesUserVsAdminRoles() {
        // 1) Unauthenticated access to protected endpoint -> 401
        try {
            client.get().uri("/api/v1/auth/me").retrieve().toBodilessEntity();
            throw new AssertionError("Expected 401 Unauthorized");
        } catch (HttpClientErrorException ex) {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(ex.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("UNAUTHORIZED");
        }

        // 2) Invalid JWT -> 401 INVALID_TOKEN
        try {
            client.get()
                    .uri("/api/v1/auth/me")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.token")
                    .retrieve()
                    .toBodilessEntity();
            throw new AssertionError("Expected 401 Unauthorized");
        } catch (HttpClientErrorException ex) {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(ex.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("INVALID_TOKEN");
        }

        // 3) USER can access /api/v1/auth/me, but is blocked from /api/v1/admin/ping -> 403
        client.post()
                .uri("/api/v1/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new SignupRequest("normal-user@example.com", "NormalPass123!"))
                .retrieve()
                .toBodilessEntity();

        TokenResponse userToken = client.post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest("normal-user@example.com", "NormalPass123!"))
                .retrieve()
                .body(TokenResponse.class);

        MeResponse userMe = client.get()
                .uri("/api/v1/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken.accessToken())
                .retrieve()
                .body(MeResponse.class);
        assertThat(userMe).isNotNull();
        assertThat(userMe.email()).isEqualTo("normal-user@example.com");
        assertThat(userMe.role()).isEqualTo(UserRole.USER);

        try {
            client.get()
                    .uri("/api/v1/admin/ping")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken.accessToken())
                    .retrieve()
                    .toBodilessEntity();
            throw new AssertionError("Expected 403 Forbidden");
        } catch (HttpClientErrorException ex) {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(ex.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("FORBIDDEN");
        }

        // 4) Seeded ADMIN can login and access /api/v1/admin/ping -> 200
        TokenResponse adminToken = client.post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest("admin-seed@example.com", "AdminSeedPass123!"))
                .retrieve()
                .body(TokenResponse.class);

        @SuppressWarnings("unchecked")
        Map<String, Object> adminPing = client.get()
                .uri("/api/v1/admin/ping")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken.accessToken())
                .retrieve()
                .body(Map.class);
        assertThat(adminPing).isNotNull();
        assertThat(adminPing.get("status")).isEqualTo("ok");
        assertThat(adminPing.get("email")).isEqualTo("admin-seed@example.com");
        assertThat(adminPing.get("role")).isEqualTo("ADMIN");
    }

    @Test
    void adminSeedIsIdempotentAndHealthRemainsPublic() {
        long countBefore = userRepository.count();
        adminAccountInitializer.initializeIfEnabled();
        long countAfter = userRepository.count();

        assertThat(countAfter).isEqualTo(countBefore);
        assertThat(userRepository.findByEmail("admin-seed@example.com"))
                .isPresent()
                .get()
                .extracting(User::getRole)
                .isEqualTo(UserRole.ADMIN);

        ResponseEntity<String> health = client.get()
                .uri("/actuator/health")
                .retrieve()
                .toEntity(String.class);
        assertThat(health.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(health.getBody()).contains("UP");
    }
}
