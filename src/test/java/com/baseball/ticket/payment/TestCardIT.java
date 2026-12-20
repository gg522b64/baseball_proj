package com.baseball.ticket.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.baseball.ticket.auth.dto.LoginRequest;
import com.baseball.ticket.auth.dto.SignupRequest;
import com.baseball.ticket.auth.dto.TokenResponse;
import com.baseball.ticket.common.exception.ErrorResponse;
import com.baseball.ticket.payment.dto.CardResponse;
import com.baseball.ticket.payment.dto.RegisterCardRequest;
import com.baseball.ticket.support.IntegrationTestContainers;
import com.redis.testcontainers.RedisContainer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
class TestCardIT {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final String VISA_NUMBER = "4111111111111111";

    @Container
    static final PostgreSQLContainer POSTGRES = IntegrationTestContainers.postgres();

    @Container
    static final RedisContainer REDIS = IntegrationTestContainers.redis();

    @Container
    static final KafkaContainer KAFKA = IntegrationTestContainers.kafka();

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private RestClient client;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        IntegrationTestContainers.register(registry, POSTGRES, REDIS, KAFKA);
    }

    @BeforeEach
    void setUp() {
        client = RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void registersCardAndStoresOnlyLastFourDigits() {
        String token = userToken("card-owner");
        LocalDate expiresOn = todayKst().plusYears(2);

        CardResponse created = register(token, "내 카드", VISA_NUMBER, expiresOn, CardBrand.VISA);

        assertThat(created.alias()).isEqualTo("내 카드");
        assertThat(created.numberLast4()).isEqualTo("1111");
        assertThat(created.expiresOn()).isEqualTo(expiresOn);
        assertThat(created.brand()).isEqualTo(CardBrand.VISA);

        String storedLast4 = jdbcTemplate.queryForObject(
                "SELECT number_last4 FROM test_cards WHERE id = ?",
                String.class,
                created.id()
        );
        assertThat(storedLast4).isEqualTo("1111");
        Integer fullNumberColumns = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_name = 'test_cards' AND column_name IN ('card_number', 'number', 'pan')
                """, Integer.class);
        assertThat(fullNumberColumns).isZero();

        List<CardResponse> listed = client.get()
                .uri("/api/v1/cards")
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .retrieve()
                .body(new ParameterizedTypeReference<>() {
                });
        assertThat(listed).extracting(CardResponse::id).contains(created.id());
        assertThat(listed).allMatch(card -> card.numberLast4().length() == 4);
    }

    @Test
    void rejectsExpiredCardAndInvalidNumber() {
        String token = userToken("expired-card");
        assertError(registerError(token, "만료", VISA_NUMBER, todayKst().minusDays(1), CardBrand.MASTERCARD),
                HttpStatus.BAD_REQUEST, "CARD_EXPIRED");
        assertError(registerError(token, "짧음", "411111111111111", todayKst().plusYears(1), CardBrand.VISA),
                HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
    }

    @Test
    void acceptsCardOnExpiryDateAndMastercard() {
        String token = userToken("today-card");
        CardResponse created = register(token, "오늘까지", "5555555555554444", todayKst(), CardBrand.MASTERCARD);
        assertThat(created.expiresOn()).isEqualTo(todayKst());
        assertThat(created.brand()).isEqualTo(CardBrand.MASTERCARD);
        assertThat(created.numberLast4()).isEqualTo("4444");
    }

    @Test
    void listsOnlyOwnCardsAndBlocksAnonymousAccess() {
        String owner = userToken("list-owner");
        String other = userToken("list-other");
        CardResponse owned = register(owner, "소유", VISA_NUMBER, todayKst().plusYears(1), CardBrand.VISA);
        register(other, "다른사람", "5555555555554444", todayKst().plusYears(1), CardBrand.MASTERCARD);

        List<CardResponse> listed = client.get()
                .uri("/api/v1/cards")
                .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                .retrieve()
                .body(new ParameterizedTypeReference<>() {
                });
        assertThat(listed).extracting(CardResponse::id).containsExactly(owned.id());

        try {
            client.get().uri("/api/v1/cards").retrieve().toBodilessEntity();
            throw new AssertionError("Expected 401");
        } catch (HttpClientErrorException ex) {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
    }

    private CardResponse register(
            String token,
            String alias,
            String cardNumber,
            LocalDate expiresOn,
            CardBrand brand
    ) {
        CardResponse response = client.post()
                .uri("/api/v1/cards")
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterCardRequest(alias, cardNumber, expiresOn, brand))
                .retrieve()
                .body(CardResponse.class);
        assertThat(response).isNotNull();
        return response;
    }

    private HttpClientErrorException registerError(
            String token,
            String alias,
            String cardNumber,
            LocalDate expiresOn,
            CardBrand brand
    ) {
        try {
            register(token, alias, cardNumber, expiresOn, brand);
            throw new AssertionError("Expected client error");
        } catch (HttpClientErrorException ex) {
            return ex;
        }
    }

    private String userToken(String prefix) {
        String email = prefix + "-" + UUID.randomUUID() + "@example.com";
        client.post()
                .uri("/api/v1/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new SignupRequest(email, "UserPass123!"))
                .retrieve()
                .toBodilessEntity();
        return client.post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest(email, "UserPass123!"))
                .retrieve()
                .body(TokenResponse.class)
                .accessToken();
    }

    private LocalDate todayKst() {
        return jdbcTemplate.queryForObject("SELECT clock_timestamp()", (rs, rowNum) -> rs.getTimestamp(1).toInstant())
                .atZone(KST)
                .toLocalDate();
    }

    private void assertError(HttpClientErrorException error, HttpStatus status, String code) {
        assertThat(error.getStatusCode()).isEqualTo(status);
        assertThat(error.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo(code);
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }
}
