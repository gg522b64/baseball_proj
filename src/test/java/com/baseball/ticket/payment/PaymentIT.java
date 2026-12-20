package com.baseball.ticket.payment;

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
import com.baseball.ticket.payment.dto.CardResponse;
import com.baseball.ticket.payment.dto.PaymentRequest;
import com.baseball.ticket.payment.dto.PaymentResponse;
import com.baseball.ticket.payment.dto.RegisterCardRequest;
import com.baseball.ticket.reservation.HoldExpirationService;
import com.baseball.ticket.reservation.Reservation;
import com.baseball.ticket.reservation.ReservationRepository;
import com.baseball.ticket.reservation.ReservationStatus;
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
 * 선점 만료 정각의 DB 시계는 고정할 수 없어 통합 테스트에서 재현하지 않는다.
 * 정각 비교는 {@code GameTimePolicyTest}에서 검증한다.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.admin.seed.enabled=true",
                "app.admin.seed.email=pay-admin@example.com",
                "app.admin.seed.password=PayAdmin123!"
        }
)
@Testcontainers(disabledWithoutDocker = true)
class PaymentIT {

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
    private HoldExpirationService holdExpirationService;

    @Autowired
    private PaymentProbe paymentProbe;

    @Autowired
    private PaymentRandom paymentRandom;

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
        adminToken = login("pay-admin@example.com", "PayAdmin123!");
    }

    @AfterEach
    void resetHooks() {
        paymentProbe.reset();
        paymentRandom.reset();
    }

    @Test
    void paysHeldReservationWithPriceSnapshotAndConfirmsSeat() {
        Held held = heldFixture("정상결제");
        jdbcTemplate.update("UPDATE game_section_prices SET price = 99000 WHERE game_id = ?", held.gameId());

        PaymentResponse paid = pay(held.token(), held.reservationId(), held.cardId(), "pay-ok-" + held.reservationId());

        assertThat(paid.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(paid.amount()).isEqualTo(12_000);
        assertThat(paid.reservationStatus()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(paid.seatStatus()).isEqualTo(GameSeatStatus.SOLD);
        Reservation reservation = reservationRepository.findById(held.reservationId()).orElseThrow();
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(reservation.getPriceSnapshot()).isEqualTo(12_000);
        assertThat(gameSeatRepository.findById(held.gameSeatId()).orElseThrow().getStatus())
                .isEqualTo(GameSeatStatus.SOLD);
        Integer outboxCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM outbox_events
                WHERE event_type = 'RESERVATION_CONFIRMED' AND aggregate_id = ?
                """, Integer.class, held.reservationId());
        assertThat(outboxCount).isEqualTo(1);
    }

    @Test
    void rejectsOtherUsersCardAndOtherUsersReservation() {
        Held held = heldFixture("소유권");
        String other = userToken("other-payer");
        CardResponse otherCard = registerCard(other);

        assertError(payError(held.token(), held.reservationId(), otherCard.id(), "foreign-card"),
                HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertError(payError(other, held.reservationId(), otherCard.id(), "foreign-res"),
                HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertThat(reservationRepository.findById(held.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.HELD);
    }

    @Test
    void allowsPaymentJustBeforeExpiryAndRejectsAfterExpiry() {
        Held payable = heldFixture("만료직전");
        jdbcTemplate.update("""
                UPDATE reservations
                SET hold_expires_at = clock_timestamp() + interval '2 seconds'
                WHERE id = ?
                """, payable.reservationId());
        PaymentResponse paid = pay(payable.token(), payable.reservationId(), payable.cardId(), "before-expiry");
        assertThat(paid.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);

        Held expired = heldFixture("만료직후");
        expireHold(expired.reservationId());
        assertError(payError(expired.token(), expired.reservationId(), expired.cardId(), "after-expiry"),
                HttpStatus.CONFLICT, "HOLD_EXPIRED");
        assertThat(paymentRepository.findByReservationId(expired.reservationId())).isEmpty();
        assertThat(reservationRepository.findById(expired.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.HELD);
    }

    @Test
    void allowsPaymentAfterGameStartWhenHoldIsStillValid() {
        Held held = heldFixture("경기시작후");
        jdbcTemplate.update("""
                UPDATE games
                SET starts_at = clock_timestamp() - interval '1 hour',
                    sales_starts_at = (
                        ((((clock_timestamp() - interval '1 hour') AT TIME ZONE 'Asia/Seoul')::date - 7)::timestamp)
                        AT TIME ZONE 'Asia/Seoul'
                    )
                WHERE id = ?
                """, held.gameId());

        PaymentResponse paid = pay(held.token(), held.reservationId(), held.cardId(), "after-start");
        assertThat(paid.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(paid.reservationStatus()).isEqualTo(ReservationStatus.CONFIRMED);
    }

    @Test
    void failsPaymentWhenCardExpiresAfterRegistrationAndReleasesSeat() {
        Held held = heldFixture("결제만료카드");
        jdbcTemplate.update("UPDATE test_cards SET expires_on = ? WHERE id = ?",
                todayKst().minusDays(1), held.cardId());

        PaymentResponse failed = pay(held.token(), held.reservationId(), held.cardId(), "card-expired-pay");

        assertThat(failed.paymentStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(failed.failureReason()).isEqualTo(PaymentFailureReasons.CARD_EXPIRED);
        assertThat(failed.reservationStatus()).isEqualTo(ReservationStatus.PAYMENT_FAILED);
        assertThat(failed.seatStatus()).isEqualTo(GameSeatStatus.AVAILABLE);
        assertThat(gameSeatRepository.findById(held.gameSeatId()).orElseThrow().getStatus())
                .isEqualTo(GameSeatStatus.AVAILABLE);
    }

    @Test
    void retriesOnlyAfterNewHoldWhenMockPaymentFails() {
        Held held = heldFixture("확률실패");
        paymentRandom.failNext(1);

        PaymentResponse failed = pay(held.token(), held.reservationId(), held.cardId(), "mock-fail");
        assertThat(failed.paymentStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(failed.failureReason()).isEqualTo(PaymentFailureReasons.MOCK_DECLINED);
        assertThat(failed.reservationStatus()).isEqualTo(ReservationStatus.PAYMENT_FAILED);
        assertThat(gameSeatRepository.findById(held.gameSeatId()).orElseThrow().getStatus())
                .isEqualTo(GameSeatStatus.AVAILABLE);

        PaymentResponse sameHoldRetry = pay(held.token(), held.reservationId(), held.cardId(), "retry-same-hold");
        assertThat(sameHoldRetry.paymentId()).isEqualTo(failed.paymentId());
        assertThat(sameHoldRetry.paymentStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(reservationRepository.findById(held.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.PAYMENT_FAILED);

        HoldResponse reheld = hold(held.token(), held.gameId(), held.seatId());
        PaymentResponse retried = pay(held.token(), reheld.reservationId(), held.cardId(), "retry-new-hold");
        assertThat(retried.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(retried.reservationId()).isNotEqualTo(held.reservationId());
    }

    @Test
    void preventsDuplicatePaymentOnSameReservation() {
        Held held = heldFixture("중복결제");
        PaymentResponse first = pay(held.token(), held.reservationId(), held.cardId(), "dup-1");
        PaymentResponse second = pay(held.token(), held.reservationId(), held.cardId(), "dup-2");

        assertThat(second.paymentId()).isEqualTo(first.paymentId());
        assertThat(paymentRepository.findAll().stream()
                .filter(payment -> payment.getReservationId().equals(held.reservationId()))
                .count()).isEqualTo(1);
        assertThat(reservationRepository.findById(held.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CONFIRMED);
    }

    @Test
    void concurrentSameKeyReturnsSinglePaymentResult() throws Exception {
        Held held = heldFixture("동시키");
        String key = "same-key-" + held.reservationId();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<PaymentResponse> first = executor.submit(() -> {
                start.await();
                return pay(held.token(), held.reservationId(), held.cardId(), key);
            });
            Future<PaymentResponse> second = executor.submit(() -> {
                start.await();
                return pay(held.token(), held.reservationId(), held.cardId(), key);
            });
            start.countDown();
            PaymentResponse left = first.get();
            PaymentResponse right = second.get();
            assertThat(left.paymentId()).isEqualTo(right.paymentId());
            assertThat(left.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        } finally {
            executor.shutdownNow();
        }
        assertThat(paymentRepository.findAll().stream()
                .filter(payment -> payment.getReservationId().equals(held.reservationId()))
                .count()).isEqualTo(1);
    }

    @Test
    void rejectsSameKeyWithDifferentRequestWithoutLeakingOriginal() {
        Held first = heldFixture("키충돌1");
        Held second = heldFixture("키충돌2");
        String key = "shared-key-" + UUID.randomUUID();
        pay(first.token(), first.reservationId(), first.cardId(), key);

        HttpClientErrorException error = payError(second.token(), second.reservationId(), second.cardId(), key);
        assertError(error, HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_MISMATCH");
        ErrorResponse body = error.getResponseBodyAs(ErrorResponse.class);
        assertThat(body.message()).doesNotContain(String.valueOf(first.reservationId()));
        assertThat(body.message()).doesNotContain(String.valueOf(first.cardId()));
        assertThat(body.path()).isEqualTo("/api/v1/reservations/" + second.reservationId() + "/payments");
        assertThat(paymentRepository.findByReservationId(second.reservationId())).isEmpty();
    }

    @Test
    void expiresIdempotencyKeyAtKstMidnightAndAllowsReuse() {
        Held first = heldFixture("자정만료1");
        String key = "midnight-key-" + UUID.randomUUID();
        PaymentResponse paid = pay(first.token(), first.reservationId(), first.cardId(), key);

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
        assertThat(paid.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);

        jdbcTemplate.update("""
                UPDATE idempotency_keys
                SET completed_at = (((clock_timestamp() AT TIME ZONE 'Asia/Seoul')::date - 1)::timestamp
                        AT TIME ZONE 'Asia/Seoul') + interval '12 hours',
                    expires_at = ((clock_timestamp() AT TIME ZONE 'Asia/Seoul')::date)::timestamp
                        AT TIME ZONE 'Asia/Seoul'
                WHERE idempotency_key = ?
                """, key);

        Held second = heldFixture("자정만료2");
        PaymentResponse reused = pay(second.token(), second.reservationId(), second.cardId(), key);
        assertThat(reused.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(reused.reservationId()).isEqualTo(second.reservationId());
        assertThat(paymentRepository.findByReservationId(first.reservationId())).isPresent();
    }

    @Test
    void paymentAndSchedulerRaceLeavesSingleValidTransition() throws Exception {
        Held valid = heldFixture("경합유효");
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Integer> payment = executor.submit(() -> {
                start.await();
                return payStatus(valid.token(), valid.reservationId(), valid.cardId(), "race-valid");
            });
            Future<Integer> scheduler = executor.submit(() -> {
                start.await();
                holdExpirationService.expireDueHolds();
                return 0;
            });
            start.countDown();
            assertThat(payment.get()).isEqualTo(200);
            scheduler.get();
        } finally {
            executor.shutdownNow();
        }
        assertThat(reservationRepository.findById(valid.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(gameSeatRepository.findById(valid.gameSeatId()).orElseThrow().getStatus())
                .isEqualTo(GameSeatStatus.SOLD);

        Held expired = heldFixture("경합만료");
        expireHold(expired.reservationId());
        ExecutorService race = Executors.newFixedThreadPool(2);
        CountDownLatch expiredStart = new CountDownLatch(1);
        try {
            Future<Integer> payment = race.submit(() -> {
                expiredStart.await();
                return payStatus(expired.token(), expired.reservationId(), expired.cardId(), "race-expired");
            });
            Future<Integer> scheduler = race.submit(() -> {
                expiredStart.await();
                holdExpirationService.expireDueHolds();
                return 0;
            });
            expiredStart.countDown();
            assertThat(payment.get()).isEqualTo(409);
            scheduler.get();
        } finally {
            race.shutdownNow();
        }
        holdExpirationService.expireDueHolds();
        assertThat(reservationRepository.findById(expired.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.EXPIRED);
        assertThat(gameSeatRepository.findById(expired.gameSeatId()).orElseThrow().getStatus())
                .isEqualTo(GameSeatStatus.AVAILABLE);
        assertThat(paymentRepository.findByReservationId(expired.reservationId())).isEmpty();
    }

    @Test
    void rollsBackPaymentReservationSeatAndKeyOnTechnicalFailure() {
        Held held = heldFixture("롤백");
        paymentProbe.failNextRequest();
        try {
            pay(held.token(), held.reservationId(), held.cardId(), "rollback-key");
            throw new AssertionError("Expected server error");
        } catch (HttpServerErrorException ex) {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        }

        assertThat(reservationRepository.findById(held.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.HELD);
        assertThat(gameSeatRepository.findById(held.gameSeatId()).orElseThrow().getStatus())
                .isEqualTo(GameSeatStatus.HELD);
        assertThat(paymentRepository.findByReservationId(held.reservationId())).isEmpty();
        Integer keys = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM idempotency_keys WHERE idempotency_key = ?",
                Integer.class,
                "rollback-key"
        );
        assertThat(keys).isZero();

        PaymentResponse retried = pay(held.token(), held.reservationId(), held.cardId(), "rollback-key");
        assertThat(retried.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
    }

    @Test
    void sameKeyReplayReturnsCurrentStateWithoutRepaying() {
        Held held = heldFixture("재시도");
        String key = "replay-" + held.reservationId();
        PaymentResponse first = pay(held.token(), held.reservationId(), held.cardId(), key);
        PaymentResponse replay = pay(held.token(), held.reservationId(), held.cardId(), key);
        assertThat(replay.paymentId()).isEqualTo(first.paymentId());
        assertThat(replay.reservationStatus()).isEqualTo(ReservationStatus.CONFIRMED);
    }

    private Held heldFixture(String label) {
        Fixture fixture = salesOpenFixture(label);
        String token = userToken(label);
        HoldResponse held = hold(token, fixture.gameId(), fixture.saleSeatIds().get(0));
        CardResponse card = registerCard(token);
        return new Held(
                token,
                fixture.gameId(),
                fixture.saleSeatIds().get(0),
                held.gameSeatId(),
                held.reservationId(),
                card.id()
        );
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
        Long stadiumId = createStadium("결제장-" + suffix);
        Long saleSectionId = createSection(stadiumId, "S01", "판매 구역");
        registerSeats(stadiumId, "S01", "A", 1, saleSeatCount);
        Long homeTeamId = createTeam("결제홈-" + suffix);
        Long awayTeamId = createTeam("결제외-" + suffix);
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
                .body(new RegisterCardRequest("결제카드", VISA_NUMBER, todayKst().plusYears(2), CardBrand.VISA))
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

    private HttpClientErrorException payError(String token, Long reservationId, Long cardId, String idempotencyKey) {
        try {
            pay(token, reservationId, cardId, idempotencyKey);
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

    private record Held(
            String token,
            Long gameId,
            Long seatId,
            Long gameSeatId,
            Long reservationId,
            Long cardId
    ) {
    }
}
