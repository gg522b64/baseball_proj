package com.baseball.ticket.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.baseball.ticket.auth.dto.LoginRequest;
import com.baseball.ticket.auth.dto.SignupRequest;
import com.baseball.ticket.auth.dto.TokenResponse;
import com.baseball.ticket.common.exception.ErrorResponse;
import com.baseball.ticket.game.Game;
import com.baseball.ticket.game.GameRepository;
import com.baseball.ticket.game.GameSeat;
import com.baseball.ticket.game.GameSeatRepository;
import com.baseball.ticket.game.GameSeatStatus;
import com.baseball.ticket.game.GameSectionPrice;
import com.baseball.ticket.game.GameSectionPriceRepository;
import com.baseball.ticket.payment.CardBrand;
import com.baseball.ticket.payment.PaymentRepository;
import com.baseball.ticket.payment.PaymentStatus;
import com.baseball.ticket.payment.dto.CardResponse;
import com.baseball.ticket.payment.dto.PaymentRequest;
import com.baseball.ticket.payment.dto.PaymentResponse;
import com.baseball.ticket.payment.dto.RegisterCardRequest;
import com.baseball.ticket.refund.RefundRepository;
import com.baseball.ticket.refund.RefundStatus;
import com.baseball.ticket.reservation.dto.CancellationResponse;
import com.baseball.ticket.reservation.dto.HoldResponse;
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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 취소 마감 정각의 DB 시계는 고정할 수 없어 통합 테스트에서 재현하지 않는다.
 * 정각 비교는 {@code GameTimePolicyTest}에서 검증한다.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.admin.seed.enabled=true",
                "app.admin.seed.email=cancel-admin@example.com",
                "app.admin.seed.password=CancelAdmin123!"
        }
)
@Testcontainers(disabledWithoutDocker = true)
class CancellationIT {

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
    private PaymentRepository paymentRepository;

    @Autowired
    private RefundRepository refundRepository;

    @Autowired
    private HoldExpirationService holdExpirationService;

    @Autowired
    private CancellationProbe cancellationProbe;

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
        adminToken = login("cancel-admin@example.com", "CancelAdmin123!");
    }

    @AfterEach
    void resetProbe() {
        cancellationProbe.reset();
    }

    @Test
    void cancelsConfirmedReservationAndCreatesRequestedRefund() {
        Confirmed confirmed = confirmedFixture("정상취소");

        CancellationResponse cancelled = cancel(confirmed.token(), confirmed.reservationId(), "cancel-ok");

        assertThat(cancelled.reservationStatus()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(cancelled.seatStatus()).isEqualTo(GameSeatStatus.AVAILABLE);
        assertThat(cancelled.refundStatus()).isEqualTo(RefundStatus.REQUESTED);
        assertThat(reservationRepository.findById(confirmed.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CANCELLED);
        assertThat(gameSeatRepository.findById(confirmed.gameSeatId()).orElseThrow().getStatus())
                .isEqualTo(GameSeatStatus.AVAILABLE);
        assertThat(refundRepository.findByReservationId(confirmed.reservationId()).orElseThrow().getStatus())
                .isEqualTo(RefundStatus.REQUESTED);
        Integer outboxCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM outbox_events
                WHERE event_type = 'REFUND_REQUESTED' AND aggregate_id = ? AND publish_status = 'PENDING'
                """, Integer.class, confirmed.reservationId());
        assertThat(outboxCount).isEqualTo(1);
    }

    @Test
    void allowsCancelJustBeforeDeadlineAndRejectsAfterDeadline() {
        Confirmed open = confirmedFixture("마감직전");
        jdbcTemplate.update("""
                UPDATE games
                SET starts_at = deadline.starts_at,
                    sales_starts_at = (
                        (((deadline.starts_at AT TIME ZONE 'Asia/Seoul')::date - 7)::timestamp)
                        AT TIME ZONE 'Asia/Seoul'
                    )
                FROM (SELECT clock_timestamp() + interval '2 hours' + interval '2 seconds' AS starts_at) deadline
                WHERE games.id = ?
                """, open.gameId());
        CancellationResponse cancelled = cancel(open.token(), open.reservationId(), "before-deadline");
        assertThat(cancelled.reservationStatus()).isEqualTo(ReservationStatus.CANCELLED);

        Confirmed closed = confirmedFixture("마감이후");
        jdbcTemplate.update("""
                UPDATE games
                SET starts_at = deadline.starts_at,
                    sales_starts_at = (
                        (((deadline.starts_at AT TIME ZONE 'Asia/Seoul')::date - 7)::timestamp)
                        AT TIME ZONE 'Asia/Seoul'
                    )
                FROM (SELECT clock_timestamp() + interval '2 hours' - interval '1 second' AS starts_at) deadline
                WHERE games.id = ?
                """, closed.gameId());
        assertError(cancelError(closed.token(), closed.reservationId(), "after-deadline"),
                HttpStatus.CONFLICT, "CANCELLATION_CLOSED");
        assertThat(reservationRepository.findById(closed.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(refundRepository.findByReservationId(closed.reservationId())).isEmpty();
    }

    @Test
    void rejectsOtherUsersCancellation() {
        Confirmed confirmed = confirmedFixture("취소소유권");
        String other = userToken("other-canceller");
        assertError(cancelError(other, confirmed.reservationId(), "foreign-cancel"),
                HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertThat(reservationRepository.findById(confirmed.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CONFIRMED);
    }

    @Test
    void rejectsCancelWhenReservationIsNotConfirmed() {
        Fixture fixture = salesOpenFixture("미확정");
        String token = userToken("held-only");
        HoldResponse held = hold(token, fixture.gameId(), fixture.saleSeatIds().get(0));
        assertError(cancelError(token, held.reservationId(), "held-cancel"),
                HttpStatus.CONFLICT, "RESERVATION_NOT_CANCELLABLE");
    }

    @Test
    void blocksRefundWhenSucceededPaymentIsMissing() {
        Confirmed confirmed = confirmedFixture("결제없음");
        jdbcTemplate.update("DELETE FROM payments WHERE reservation_id = ?", confirmed.reservationId());

        assertError(cancelError(confirmed.token(), confirmed.reservationId(), "no-payment"),
                HttpStatus.CONFLICT, "PAYMENT_NOT_SUCCEEDED");
        assertThat(reservationRepository.findById(confirmed.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(refundRepository.findByReservationId(confirmed.reservationId())).isEmpty();
    }

    @Test
    void releasesSeatImmediatelyAndAllowsAnotherUserToHoldBeforeRefundCompletes() {
        Confirmed confirmed = confirmedFixture("즉시반환");
        cancel(confirmed.token(), confirmed.reservationId(), "release-now");

        assertThat(gameSeatRepository.findById(confirmed.gameSeatId()).orElseThrow().getStatus())
                .isEqualTo(GameSeatStatus.AVAILABLE);
        assertThat(refundRepository.findByReservationId(confirmed.reservationId()).orElseThrow().getStatus())
                .isEqualTo(RefundStatus.REQUESTED);

        HoldResponse taken = hold(userToken("reholder"), confirmed.gameId(), confirmed.seatId());
        assertThat(taken.status()).isEqualTo(ReservationStatus.HELD);
        assertThat(refundRepository.findByReservationId(confirmed.reservationId()).orElseThrow().getStatus())
                .isEqualTo(RefundStatus.REQUESTED);
    }

    @Test
    void sameKeyReplayReturnsCurrentCancellationWithoutCreatingAnotherRefund() {
        Confirmed confirmed = confirmedFixture("취소재시도");
        String key = "replay-cancel-" + confirmed.reservationId();
        CancellationResponse first = cancel(confirmed.token(), confirmed.reservationId(), key);
        CancellationResponse replay = cancel(confirmed.token(), confirmed.reservationId(), key);

        assertThat(replay.refundId()).isEqualTo(first.refundId());
        assertThat(refundRepository.findAll().stream()
                .filter(refund -> refund.getReservationId().equals(confirmed.reservationId()))
                .count()).isEqualTo(1);
    }

    @Test
    void rejectsSameKeyWithDifferentCancellationRequest() {
        Confirmed first = confirmedFixture("취소키충돌1");
        Confirmed second = confirmedFixture("취소키충돌2");
        String key = "shared-cancel-" + UUID.randomUUID();
        cancel(first.token(), first.reservationId(), key);

        HttpClientErrorException error = cancelError(second.token(), second.reservationId(), key);
        assertError(error, HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_MISMATCH");
        ErrorResponse body = error.getResponseBodyAs(ErrorResponse.class);
        assertThat(body.message()).doesNotContain(String.valueOf(first.reservationId()));
        assertThat(refundRepository.findByReservationId(second.reservationId())).isEmpty();
    }

    @Test
    void differentKeysOnSameReservationDoNotCreateSecondRefund() {
        Confirmed confirmed = confirmedFixture("다른키취소");
        CancellationResponse first = cancel(confirmed.token(), confirmed.reservationId(), "cancel-a");
        CancellationResponse second = cancel(confirmed.token(), confirmed.reservationId(), "cancel-b");

        assertThat(second.refundId()).isEqualTo(first.refundId());
        assertThat(refundRepository.findAll().stream()
                .filter(refund -> refund.getReservationId().equals(confirmed.reservationId()))
                .count()).isEqualTo(1);
        Integer outboxCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM outbox_events
                WHERE event_type = 'REFUND_REQUESTED' AND aggregate_id = ?
                """, Integer.class, confirmed.reservationId());
        assertThat(outboxCount).isEqualTo(1);
    }

    @Test
    void paymentAndCancellationCannotShareTheSameIdempotencyKey() {
        Confirmed confirmed = confirmedFixture("결제취소키");
        String key = "pay-then-cancel-" + confirmed.reservationId();
        // fixture already paid with a different key; reuse a fresh payment key on another hold
        Fixture fixture = salesOpenFixture("키공유");
        String token = userToken("share-key");
        HoldResponse held = hold(token, fixture.gameId(), fixture.saleSeatIds().get(0));
        CardResponse card = registerCard(token);
        pay(token, held.reservationId(), card.id(), key);

        assertError(cancelError(token, held.reservationId(), key),
                HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_MISMATCH");
        assertThat(reservationRepository.findById(held.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(confirmed.reservationId()).isPositive();
    }

    @Test
    void expiresCancellationKeyAtKstMidnightAndAllowsReuse() {
        Confirmed first = confirmedFixture("취소자정1");
        String key = "cancel-midnight-" + UUID.randomUUID();
        cancel(first.token(), first.reservationId(), key);

        Instant completedAt = jdbcTemplate.queryForObject(
                "SELECT completed_at FROM idempotency_keys WHERE idempotency_key = ?",
                (rs, rowNum) -> rs.getTimestamp(1).toInstant(),
                key
        );
        Instant expiresAt = jdbcTemplate.queryForObject(
                "SELECT expires_at FROM idempotency_keys WHERE idempotency_key = ?",
                (rs, rowNum) -> rs.getTimestamp(1).toInstant(),
                key
        );
        Instant expected = completedAt.atZone(KST).toLocalDate().plusDays(1).atStartOfDay(KST).toInstant();
        assertThat(expiresAt).isEqualTo(expected);

        jdbcTemplate.update("""
                UPDATE idempotency_keys
                SET completed_at = (((clock_timestamp() AT TIME ZONE 'Asia/Seoul')::date - 1)::timestamp
                        AT TIME ZONE 'Asia/Seoul') + interval '12 hours',
                    expires_at = ((clock_timestamp() AT TIME ZONE 'Asia/Seoul')::date)::timestamp
                        AT TIME ZONE 'Asia/Seoul'
                WHERE idempotency_key = ?
                """, key);

        Confirmed second = confirmedFixture("취소자정2");
        CancellationResponse reused = cancel(second.token(), second.reservationId(), key);
        assertThat(reused.reservationStatus()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(reused.reservationId()).isEqualTo(second.reservationId());
        assertThat(refundRepository.findByReservationId(first.reservationId())).isPresent();
    }

    @Test
    void concurrentCancellationsCreateSingleRefund() throws Exception {
        Confirmed confirmed = confirmedFixture("동시취소");
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<CancellationResponse> first = executor.submit(() -> {
                start.await();
                return cancel(confirmed.token(), confirmed.reservationId(), "concurrent-a");
            });
            Future<CancellationResponse> second = executor.submit(() -> {
                start.await();
                return cancel(confirmed.token(), confirmed.reservationId(), "concurrent-b");
            });
            start.countDown();
            CancellationResponse left = first.get();
            CancellationResponse right = second.get();
            assertThat(left.refundId()).isEqualTo(right.refundId());
            assertThat(left.reservationStatus()).isEqualTo(ReservationStatus.CANCELLED);
        } finally {
            executor.shutdownNow();
        }
        assertThat(refundRepository.findAll().stream()
                .filter(refund -> refund.getReservationId().equals(confirmed.reservationId()))
                .count()).isEqualTo(1);
        assertThat(gameSeatRepository.findById(confirmed.gameSeatId()).orElseThrow().getStatus())
                .isEqualTo(GameSeatStatus.AVAILABLE);
    }

    @Test
    void paymentAndCancellationRaceKeepsConsistentState() throws Exception {
        Fixture fixture = salesOpenFixture("결제취소경합");
        String token = userToken("pay-cancel-race");
        HoldResponse held = hold(token, fixture.gameId(), fixture.saleSeatIds().get(0));
        CardResponse card = registerCard(token);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Integer> payment = executor.submit(() -> {
                start.await();
                return payStatus(token, held.reservationId(), card.id(), "race-pay");
            });
            Future<Integer> cancellation = executor.submit(() -> {
                start.await();
                return cancelStatus(token, held.reservationId(), "race-cancel");
            });
            start.countDown();
            int payStatus = payment.get();
            int cancelStatus = cancellation.get();
            assertThat(payStatus).isEqualTo(200);
            assertThat(cancelStatus).isIn(200, 409);
        } finally {
            executor.shutdownNow();
        }

        Reservation reservation = reservationRepository.findById(held.reservationId()).orElseThrow();
        GameSeat seat = gameSeatRepository.findById(held.gameSeatId()).orElseThrow();
        if (reservation.getStatus() == ReservationStatus.CANCELLED) {
            assertThat(seat.getStatus()).isEqualTo(GameSeatStatus.AVAILABLE);
            assertThat(refundRepository.findByReservationId(held.reservationId())).isPresent();
            assertThat(paymentRepository.findByReservationId(held.reservationId()).orElseThrow().getStatus())
                    .isEqualTo(PaymentStatus.SUCCEEDED);
        } else {
            assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
            assertThat(seat.getStatus()).isEqualTo(GameSeatStatus.SOLD);
            assertThat(refundRepository.findByReservationId(held.reservationId())).isEmpty();
        }
    }

    @Test
    void schedulerDoesNotChangeConfirmedOrCancelledReservation() {
        Confirmed confirmed = confirmedFixture("스케줄러취소");
        holdExpirationService.expireDueHolds();
        assertThat(reservationRepository.findById(confirmed.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CONFIRMED);

        cancel(confirmed.token(), confirmed.reservationId(), "after-scheduler");
        holdExpirationService.expireDueHolds();
        assertThat(reservationRepository.findById(confirmed.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CANCELLED);
        assertThat(gameSeatRepository.findById(confirmed.gameSeatId()).orElseThrow().getStatus())
                .isEqualTo(GameSeatStatus.AVAILABLE);
    }

    @Test
    void rollsBackCancellationRefundOutboxAndKeyOnTechnicalFailure() {
        Confirmed confirmed = confirmedFixture("취소롤백");
        cancellationProbe.failNextRequest();
        try {
            cancel(confirmed.token(), confirmed.reservationId(), "cancel-rollback");
            throw new AssertionError("Expected server error");
        } catch (HttpServerErrorException ex) {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        }

        assertThat(reservationRepository.findById(confirmed.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(gameSeatRepository.findById(confirmed.gameSeatId()).orElseThrow().getStatus())
                .isEqualTo(GameSeatStatus.SOLD);
        assertThat(refundRepository.findByReservationId(confirmed.reservationId())).isEmpty();
        Integer outboxCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM outbox_events
                WHERE event_type = 'REFUND_REQUESTED' AND aggregate_id = ?
                """, Integer.class, confirmed.reservationId());
        assertThat(outboxCount).isZero();
        Integer keys = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM idempotency_keys WHERE idempotency_key = ?",
                Integer.class,
                "cancel-rollback"
        );
        assertThat(keys).isZero();

        CancellationResponse retried = cancel(confirmed.token(), confirmed.reservationId(), "cancel-rollback");
        assertThat(retried.reservationStatus()).isEqualTo(ReservationStatus.CANCELLED);
    }

    private Confirmed confirmedFixture(String label) {
        Fixture fixture = salesOpenFixture(label);
        String token = userToken(label);
        HoldResponse held = hold(token, fixture.gameId(), fixture.saleSeatIds().get(0));
        CardResponse card = registerCard(token);
        pay(token, held.reservationId(), card.id(), "pay-" + held.reservationId());
        return new Confirmed(token, fixture.gameId(), fixture.saleSeatIds().get(0), held.gameSeatId(), held.reservationId());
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
        Long stadiumId = createStadium("취소장-" + suffix);
        Long saleSectionId = createSection(stadiumId, "S01", "판매 구역");
        registerSeats(stadiumId, "S01", "A", 1, saleSeatCount);
        Long homeTeamId = createTeam("취소홈-" + suffix);
        Long awayTeamId = createTeam("취소원정-" + suffix);
        assignHome(homeTeamId, stadiumId);
        List<Long> saleSeatIds = seatRepository.findAllBySectionIdOrderByRowLabelAscSeatNumberAsc(saleSectionId)
                .stream()
                .map(Seat::getId)
                .toList();
        return new Catalog(stadiumId, saleSectionId, homeTeamId, awayTeamId, saleSeatIds);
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
                .body(new RegisterCardRequest("취소카드", VISA_NUMBER, todayKst().plusYears(2), CardBrand.VISA))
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

    private HttpClientErrorException cancelError(String token, Long reservationId, String idempotencyKey) {
        try {
            cancel(token, reservationId, idempotencyKey);
            throw new AssertionError("Expected client error");
        } catch (HttpClientErrorException ex) {
            return ex;
        }
    }

    private int payStatus(String token, Long reservationId, Long cardId, String idempotencyKey) {
        try {
            return client.post()
                    .uri("/api/v1/reservations/{reservationId}/payments", reservationId)
                    .header(HttpHeaders.AUTHORIZATION, bearer(token))
                    .header("Idempotency-Key", idempotencyKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new PaymentRequest(cardId))
                    .retrieve()
                    .toBodilessEntity()
                    .getStatusCode()
                    .value();
        } catch (HttpClientErrorException ex) {
            return ex.getStatusCode().value();
        }
    }

    private int cancelStatus(String token, Long reservationId, String idempotencyKey) {
        try {
            return client.post()
                    .uri("/api/v1/reservations/{reservationId}/cancellations", reservationId)
                    .header(HttpHeaders.AUTHORIZATION, bearer(token))
                    .header("Idempotency-Key", idempotencyKey)
                    .retrieve()
                    .toBodilessEntity()
                    .getStatusCode()
                    .value();
        } catch (HttpClientErrorException ex) {
            return ex.getStatusCode().value();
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
        assertThat(error.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo(code);
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }

    private record Catalog(
            Long stadiumId,
            Long saleSectionId,
            Long homeTeamId,
            Long awayTeamId,
            List<Long> saleSeatIds
    ) {
        private Fixture withGame(Long gameId) {
            return new Fixture(gameId, saleSeatIds);
        }
    }

    private record Fixture(Long gameId, List<Long> saleSeatIds) {
    }

    private record Confirmed(
            String token,
            Long gameId,
            Long seatId,
            Long gameSeatId,
            Long reservationId
    ) {
    }
}
