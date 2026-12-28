package com.baseball.ticket.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.baseball.ticket.auth.dto.LoginRequest;
import com.baseball.ticket.auth.dto.SignupRequest;
import com.baseball.ticket.auth.dto.TokenResponse;
import com.baseball.ticket.common.exception.ErrorResponse;
import com.baseball.ticket.game.Game;
import com.baseball.ticket.game.GameRepository;
import com.baseball.ticket.game.GameSeat;
import com.baseball.ticket.game.GameSeatRepository;
import com.baseball.ticket.game.GameSectionPrice;
import com.baseball.ticket.game.GameSectionPriceRepository;
import com.baseball.ticket.payment.CardBrand;
import com.baseball.ticket.payment.PaymentStatus;
import com.baseball.ticket.payment.dto.CardResponse;
import com.baseball.ticket.payment.dto.PaymentRequest;
import com.baseball.ticket.payment.dto.PaymentResponse;
import com.baseball.ticket.payment.dto.RegisterCardRequest;
import com.baseball.ticket.refund.RefundStatus;
import com.baseball.ticket.reservation.dto.CancellationResponse;
import com.baseball.ticket.reservation.dto.HoldResponse;
import com.baseball.ticket.reservation.dto.ReservationQueryResponse;
import com.baseball.ticket.seat.Seat;
import com.baseball.ticket.seat.SeatRepository;
import com.baseball.ticket.seat.dto.BulkSeatRegistrationRequest;
import com.baseball.ticket.seat.dto.SeatRangeRequest;
import com.baseball.ticket.stadium.dto.CreateSectionRequest;
import com.baseball.ticket.stadium.dto.CreateStadiumRequest;
import com.baseball.ticket.stadium.dto.SectionResponse;
import com.baseball.ticket.stadium.dto.StadiumResponse;
import com.baseball.ticket.support.IntegrationTestContainers;
import com.baseball.ticket.team.dto.AssignHomeStadiumRequest;
import com.baseball.ticket.team.dto.CreateTeamRequest;
import com.baseball.ticket.team.dto.TeamResponse;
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

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.admin.seed.enabled=true",
                "app.admin.seed.email=query-admin@example.com",
                "app.admin.seed.password=QueryAdmin123!"
        }
)
@Testcontainers(disabledWithoutDocker = true)
class ReservationQueryIT {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final String VISA_NUMBER = "4111111111111111";
    private static final ParameterizedTypeReference<List<ReservationQueryResponse>> RESERVATION_LIST =
            new ParameterizedTypeReference<>() {
            };

    @Container
    static final PostgreSQLContainer POSTGRES = IntegrationTestContainers.postgres();

    @Container
    static final RedisContainer REDIS = IntegrationTestContainers.redis();

    @Container
    static final KafkaContainer KAFKA = IntegrationTestContainers.kafka();

    @LocalServerPort
    private int port;

    @Autowired
    private GameRepository gameRepository;

    @Autowired
    private GameSectionPriceRepository gameSectionPriceRepository;

    @Autowired
    private GameSeatRepository gameSeatRepository;

    @Autowired
    private SeatRepository seatRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private HoldExpirationService holdExpirationService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private RestClient client;
    private String adminToken;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        IntegrationTestContainers.register(registry, POSTGRES, REDIS, KAFKA);
    }

    @BeforeEach
    void setUp() {
        client = RestClient.builder().baseUrl("http://localhost:" + port).build();
        adminToken = login("query-admin@example.com", "QueryAdmin123!");
    }

    @Test
    void blocksAnonymousReservationQuery() {
        assertError(getError(null, "/api/v1/reservations"), HttpStatus.UNAUTHORIZED, "UNAUTHORIZED");
        assertError(getError(null, "/api/v1/reservations/1"), HttpStatus.UNAUTHORIZED, "UNAUTHORIZED");
    }

    @Test
    void listsOnlyOwnReservationsNewestFirst() {
        Fixture fixture = salesOpenFixture("목록");
        String owner = userToken("owner");
        String other = userToken("other");
        HoldResponse first = hold(owner, fixture.gameId(), fixture.saleSeatIds().get(0));
        HoldResponse second = hold(other, fixture.gameId(), fixture.saleSeatIds().get(1));

        List<ReservationQueryResponse> mine = list(owner);
        assertThat(mine).extracting(ReservationQueryResponse::reservationId)
                .containsExactly(first.reservationId());
        assertThat(mine.get(0).status()).isEqualTo(ReservationStatus.HELD);
        assertThat(list(other)).extracting(ReservationQueryResponse::reservationId)
                .containsExactly(second.reservationId());
    }

    @Test
    void returnsHeldReservationDetailWithoutPaymentOrRefund() {
        Fixture fixture = salesOpenFixture("선점상세");
        String token = userToken("held-owner");
        HoldResponse held = hold(token, fixture.gameId(), fixture.saleSeatIds().get(0));

        ReservationQueryResponse detail = get(token, held.reservationId());
        assertThat(detail.reservationId()).isEqualTo(held.reservationId());
        assertThat(detail.status()).isEqualTo(ReservationStatus.HELD);
        assertThat(detail.gameId()).isEqualTo(fixture.gameId());
        assertThat(detail.homeTeamName()).isEqualTo(fixture.homeTeamName());
        assertThat(detail.awayTeamName()).isEqualTo(fixture.awayTeamName());
        assertThat(detail.stadiumName()).isEqualTo(fixture.stadiumName());
        assertThat(detail.seatId()).isEqualTo(fixture.saleSeatIds().get(0));
        assertThat(detail.gameSeatId()).isEqualTo(held.gameSeatId());
        assertThat(detail.sectionCode()).isEqualTo("S01");
        assertThat(detail.rowLabel()).isEqualTo("A");
        assertThat(detail.seatNumber()).isEqualTo(1);
        assertThat(detail.gameSeatStatus()).isEqualTo("HELD");
        assertThat(detail.priceSnapshot()).isEqualTo(12_000);
        assertThat(detail.holdExpiresAt()).isEqualTo(held.holdExpiresAt());
        assertThat(detail.paymentId()).isNull();
        assertThat(detail.paymentStatus()).isNull();
        assertThat(detail.refundId()).isNull();
        assertThat(detail.refundStatus()).isNull();
        assertThat(detail.cancellable()).isFalse();
    }

    @Test
    void returnsConfirmedReservationAsCancellable() {
        Confirmed confirmed = confirmedFixture("확정상세");

        ReservationQueryResponse detail = get(confirmed.token(), confirmed.reservationId());
        assertThat(detail.status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(detail.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(detail.paymentId()).isNotNull();
        assertThat(detail.gameSeatStatus()).isEqualTo("SOLD");
        assertThat(detail.refundStatus()).isNull();
        assertThat(detail.cancellable()).isTrue();
        assertThat(detail.confirmedAt()).isNotNull();
    }

    @Test
    void hidesOtherUsersReservation() {
        Confirmed confirmed = confirmedFixture("소유권");
        String other = userToken("stranger");

        assertError(getError(other, "/api/v1/reservations/" + confirmed.reservationId()),
                HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertThat(list(other)).isEmpty();
        assertThat(reservationRepository.findById(confirmed.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CONFIRMED);
    }

    @Test
    void returnsNotFoundForMissingReservation() {
        String token = userToken("missing");
        assertError(getError(token, "/api/v1/reservations/999999"), HttpStatus.NOT_FOUND, "NOT_FOUND");
    }

    @Test
    void returnsPaymentFailedReservation() {
        Fixture fixture = salesOpenFixture("결제실패");
        String token = userToken("failed-pay");
        HoldResponse held = hold(token, fixture.gameId(), fixture.saleSeatIds().get(0));
        CardResponse card = registerCard(token);
        jdbcTemplate.update("UPDATE test_cards SET expires_on = ? WHERE id = ?",
                todayKst().minusDays(1), card.id());
        PaymentResponse failed = pay(token, held.reservationId(), card.id(), "fail-" + held.reservationId());
        assertThat(failed.paymentStatus()).isEqualTo(PaymentStatus.FAILED);

        ReservationQueryResponse detail = get(token, held.reservationId());
        assertThat(detail.status()).isEqualTo(ReservationStatus.PAYMENT_FAILED);
        assertThat(detail.paymentStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(detail.paymentFailureReason()).isEqualTo("CARD_EXPIRED");
        assertThat(detail.gameSeatStatus()).isEqualTo("AVAILABLE");
        assertThat(detail.cancellable()).isFalse();
    }

    @Test
    void returnsCancelledReservationWithRequestedRefund() {
        Confirmed confirmed = confirmedFixture("취소상세");
        CancellationResponse cancelled = cancel(confirmed.token(), confirmed.reservationId(), "cancel-query");
        assertThat(cancelled.refundStatus()).isEqualTo(RefundStatus.REQUESTED);

        ReservationQueryResponse detail = get(confirmed.token(), confirmed.reservationId());
        assertThat(detail.status()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(detail.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(detail.refundStatus()).isEqualTo(RefundStatus.REQUESTED);
        assertThat(detail.refundRequestedAt()).isNotNull();
        assertThat(detail.refundCompletedAt()).isNull();
        assertThat(detail.cancelledAt()).isNotNull();
        assertThat(detail.gameSeatStatus()).isEqualTo("AVAILABLE");
        assertThat(detail.cancellable()).isFalse();
    }

    @Test
    void marksConfirmedReservationNotCancellableAfterDeadline() {
        Confirmed confirmed = confirmedFixture("취소마감");
        jdbcTemplate.update("""
                UPDATE games
                SET starts_at = deadline.starts_at,
                    sales_starts_at = (
                        (((deadline.starts_at AT TIME ZONE 'Asia/Seoul')::date - 7)::timestamp)
                        AT TIME ZONE 'Asia/Seoul'
                    )
                FROM (SELECT clock_timestamp() + interval '2 hours' - interval '1 second' AS starts_at) deadline
                WHERE games.id = ?
                """, confirmed.gameId());

        ReservationQueryResponse detail = get(confirmed.token(), confirmed.reservationId());
        assertThat(detail.status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(detail.cancellable()).isFalse();
    }

    @Test
    void queryDoesNotExpireHeldReservation() {
        Fixture fixture = salesOpenFixture("조회비만료");
        String token = userToken("lazy-query");
        HoldResponse held = hold(token, fixture.gameId(), fixture.saleSeatIds().get(0));
        expireHold(held.reservationId());

        ReservationQueryResponse detail = get(token, held.reservationId());
        assertThat(detail.status()).isEqualTo(ReservationStatus.HELD);
        assertThat(reservationRepository.findById(held.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.HELD);

        holdExpirationService.expireDueHolds();
        ReservationQueryResponse expired = get(token, held.reservationId());
        assertThat(expired.status()).isEqualTo(ReservationStatus.EXPIRED);
        assertThat(expired.gameSeatStatus()).isEqualTo("AVAILABLE");
        assertThat(expired.cancellable()).isFalse();
    }

    private List<ReservationQueryResponse> list(String token) {
        List<ReservationQueryResponse> response = client.get()
                .uri("/api/v1/reservations")
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .retrieve()
                .body(RESERVATION_LIST);
        assertThat(response).isNotNull();
        return response;
    }

    private ReservationQueryResponse get(String token, Long reservationId) {
        ReservationQueryResponse response = client.get()
                .uri("/api/v1/reservations/{reservationId}", reservationId)
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .retrieve()
                .body(ReservationQueryResponse.class);
        assertThat(response).isNotNull();
        return response;
    }

    private HttpClientErrorException getError(String token, String uri) {
        try {
            var request = client.get().uri(uri);
            if (token != null) {
                request = request.header(HttpHeaders.AUTHORIZATION, bearer(token));
            }
            request.retrieve().toBodilessEntity();
            throw new AssertionError("Expected client error");
        } catch (HttpClientErrorException ex) {
            return ex;
        }
    }

    private Confirmed confirmedFixture(String label) {
        Fixture fixture = salesOpenFixture(label);
        String token = userToken(label);
        HoldResponse held = hold(token, fixture.gameId(), fixture.saleSeatIds().get(0));
        CardResponse card = registerCard(token);
        pay(token, held.reservationId(), card.id(), "pay-" + held.reservationId());
        return new Confirmed(token, fixture.gameId(), held.reservationId());
    }

    private Fixture salesOpenFixture(String label) {
        Catalog catalog = catalog(label, 3);
        Instant startsAt = databaseNow().atZone(KST).plusDays(3).withHour(18).withMinute(30).withSecond(0).withNano(0)
                .toInstant();
        Game game = saveGameWithSaleSeats(catalog, startsAt);
        return catalog.withGame(game.getId());
    }

    private Catalog catalog(String label, int saleSeatCount) {
        String suffix = label + "-" + UUID.randomUUID().toString().substring(0, 8);
        Long stadiumId = createStadium("조회장-" + suffix);
        Long saleSectionId = createSection(stadiumId, "S01", "판매 구역");
        registerSeats(stadiumId, "S01", "A", 1, saleSeatCount);
        Long homeTeamId = createTeam("조회홈-" + suffix);
        Long awayTeamId = createTeam("조회원-" + suffix);
        assignHome(homeTeamId, stadiumId);
        List<Seat> seats = seatRepository.findAllBySectionIdOrderByRowLabelAscSeatNumberAsc(saleSectionId);
        return new Catalog(
                stadiumId,
                "조회장-" + suffix,
                saleSectionId,
                homeTeamId,
                "조회홈-" + suffix,
                awayTeamId,
                "조회원-" + suffix,
                seats.stream().map(Seat::getId).toList()
        );
    }

    private Game saveGameWithSaleSeats(Catalog catalog, Instant startsAt) {
        Game game = gameRepository.saveAndFlush(new Game(
                catalog.homeTeamId(),
                catalog.awayTeamId(),
                catalog.stadiumId(),
                startsAt,
                startsAt.atZone(KST).toLocalDate().minusDays(7).atStartOfDay(KST).toInstant()
        ));
        gameSectionPriceRepository.saveAndFlush(new GameSectionPrice(
                game.getId(),
                catalog.stadiumId(),
                catalog.saleSectionId(),
                12_000
        ));
        for (Long seatId : catalog.saleSeatIds()) {
            gameSeatRepository.save(new GameSeat(game.getId(), catalog.saleSectionId(), seatId));
        }
        gameSeatRepository.flush();
        return game;
    }

    private HoldResponse hold(String token, Long gameId, Long seatId) {
        HoldResponse response = client.post()
                .uri("/api/v1/games/{gameId}/seats/{seatId}/holds", gameId, seatId)
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .retrieve()
                .body(HoldResponse.class);
        assertThat(response).isNotNull();
        return response;
    }

    private CardResponse registerCard(String token) {
        CardResponse response = client.post()
                .uri("/api/v1/cards")
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterCardRequest("조회카드", VISA_NUMBER, todayKst().plusYears(2), CardBrand.VISA))
                .retrieve()
                .body(CardResponse.class);
        assertThat(response).isNotNull();
        return response;
    }

    private PaymentResponse pay(String token, Long reservationId, Long cardId, String idempotencyKey) {
        PaymentResponse response = client.post()
                .uri("/api/v1/reservations/{reservationId}/payments", reservationId)
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new PaymentRequest(cardId))
                .retrieve()
                .body(PaymentResponse.class);
        assertThat(response).isNotNull();
        return response;
    }

    private CancellationResponse cancel(String token, Long reservationId, String idempotencyKey) {
        CancellationResponse response = client.post()
                .uri("/api/v1/reservations/{reservationId}/cancellations", reservationId)
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .header("Idempotency-Key", idempotencyKey)
                .retrieve()
                .body(CancellationResponse.class);
        assertThat(response).isNotNull();
        return response;
    }

    private void expireHold(Long reservationId) {
        jdbcTemplate.update("""
                UPDATE reservations
                SET held_at = clock_timestamp() - interval '6 minutes',
                    hold_expires_at = clock_timestamp() - interval '1 minute'
                WHERE id = ?
                """, reservationId);
    }

    private String userToken(String prefix) {
        String email = prefix + "-" + UUID.randomUUID() + "@example.com";
        client.post()
                .uri("/api/v1/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new SignupRequest(email, "UserPass123!"))
                .retrieve()
                .toBodilessEntity();
        return login(email, "UserPass123!");
    }

    private String login(String email, String password) {
        return client.post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest(email, password))
                .retrieve()
                .body(TokenResponse.class)
                .accessToken();
    }

    private Long createStadium(String name) {
        return client.post()
                .uri("/api/v1/admin/stadiums")
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateStadiumRequest(name, "서울", null))
                .retrieve()
                .body(StadiumResponse.class)
                .id();
    }

    private Long createSection(Long stadiumId, String code, String name) {
        return client.post()
                .uri("/api/v1/admin/stadiums/{stadiumId}/sections", stadiumId)
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateSectionRequest(code, name))
                .retrieve()
                .body(SectionResponse.class)
                .id();
    }

    private void registerSeats(Long stadiumId, String sectionCode, String row, int from, int to) {
        client.post()
                .uri("/api/v1/admin/stadiums/{stadiumId}/seat-registrations", stadiumId)
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new BulkSeatRegistrationRequest(List.of(new SeatRangeRequest(sectionCode, row, from, to))))
                .retrieve()
                .toBodilessEntity();
    }

    private Long createTeam(String name) {
        return client.post()
                .uri("/api/v1/admin/teams")
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateTeamRequest(name))
                .retrieve()
                .body(TeamResponse.class)
                .id();
    }

    private void assignHome(Long teamId, Long stadiumId) {
        client.put()
                .uri("/api/v1/admin/teams/{teamId}/home-stadium", teamId)
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new AssignHomeStadiumRequest(stadiumId))
                .retrieve()
                .toBodilessEntity();
    }

    private Instant databaseNow() {
        return jdbcTemplate.queryForObject("SELECT clock_timestamp()", (rs, rowNum) -> rs.getTimestamp(1).toInstant());
    }

    private LocalDate todayKst() {
        return databaseNow().atZone(KST).toLocalDate();
    }

    private void assertError(HttpClientErrorException error, HttpStatus status, String code) {
        assertThat(error.getStatusCode()).isEqualTo(status);
        ErrorResponse body = error.getResponseBodyAs(ErrorResponse.class);
        assertThat(body).isNotNull();
        assertThat(body.code()).isEqualTo(code);
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }

    private record Catalog(
            Long stadiumId,
            String stadiumName,
            Long saleSectionId,
            Long homeTeamId,
            String homeTeamName,
            Long awayTeamId,
            String awayTeamName,
            List<Long> saleSeatIds
    ) {
        Fixture withGame(Long gameId) {
            return new Fixture(
                    gameId,
                    stadiumName,
                    homeTeamName,
                    awayTeamName,
                    saleSeatIds
            );
        }
    }

    private record Fixture(
            Long gameId,
            String stadiumName,
            String homeTeamName,
            String awayTeamName,
            List<Long> saleSeatIds
    ) {
    }

    private record Confirmed(String token, Long gameId, Long reservationId) {
    }
}
