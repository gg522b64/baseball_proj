package com.baseball.ticket.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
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
import com.baseball.ticket.game.dto.CreateGameRequest;
import com.baseball.ticket.game.dto.GameResponse;
import com.baseball.ticket.game.dto.SectionPriceRequest;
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
 * 판매 시작·경기 시작 정각은 DB 시계를 고정할 수 없어 통합 테스트에서 재현하지 않는다.
 * 정각 비교는 {@code GameTimePolicyTest}에서 검증한다.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.admin.seed.enabled=true",
                "app.admin.seed.email=hold-admin@example.com",
                "app.admin.seed.password=HoldAdmin123!"
        }
)
@Testcontainers(disabledWithoutDocker = true)
class SeatHoldIT {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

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
    private SeatHoldProbe probe;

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
        adminToken = login("hold-admin@example.com", "HoldAdmin123!");
    }

    @AfterEach
    void clearProbe() {
        probe.reset();
    }

    @Test
    void holdsAvailableSeatAndStoresPriceSnapshotForFiveMinutes() {
        Fixture fixture = salesOpenFixture("정상");
        String token = userToken("holder");
        Long seatId = fixture.saleSeatIds().get(0);

        HoldResponse held = hold(token, fixture.gameId(), seatId);

        assertThat(held.status()).isEqualTo(ReservationStatus.HELD);
        assertThat(held.priceSnapshot()).isEqualTo(12_000);
        assertThat(Duration.between(held.heldAt(), held.holdExpiresAt())).isEqualTo(Duration.ofMinutes(5));
        assertThat(gameSeatRepository.findByGameIdAndSeatId(fixture.gameId(), seatId).orElseThrow().getStatus())
                .isEqualTo(GameSeatStatus.HELD);
        Reservation reservation = reservationRepository.findById(held.reservationId()).orElseThrow();
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.HELD);
        assertThat(reservation.getPriceSnapshot()).isEqualTo(12_000);
    }

    @Test
    void rejectsHoldBeforeSalesStartAndAfterGameStart() {
        Fixture beforeSales = registeredFutureFixture("판매전");
        String token = userToken("early");
        assertError(holdError(token, beforeSales.gameId(), beforeSales.saleSeatIds().get(0)),
                HttpStatus.CONFLICT, "HOLD_WINDOW_CLOSED");

        Fixture started = startedFixture("시작후");
        assertError(holdError(token, started.gameId(), started.saleSeatIds().get(0)),
                HttpStatus.CONFLICT, "HOLD_WINDOW_CLOSED");
    }

    @Test
    void rejectsUnsoldAndMissingGameSeats() {
        Fixture fixture = salesOpenFixture("미판매");
        String token = userToken("unsold");

        assertError(holdError(token, fixture.gameId(), fixture.offSaleSeatId()),
                HttpStatus.CONFLICT, "SEAT_NOT_ON_SALE");

        GameSeat missing = gameSeatRepository.findByGameIdAndSeatId(fixture.gameId(), fixture.saleSeatIds().get(0))
                .orElseThrow();
        gameSeatRepository.delete(missing);
        gameSeatRepository.flush();
        assertError(holdError(token, fixture.gameId(), fixture.saleSeatIds().get(0)),
                HttpStatus.CONFLICT, "SEAT_NOT_ON_SALE");
    }

    @Test
    void allowsOnlyOneWinnerAmongOneHundredConcurrentHolds() throws Exception {
        Fixture fixture = salesOpenFixture("백명");
        Long seatId = fixture.saleSeatIds().get(0);
        List<String> tokens = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            tokens.add(userToken("racer" + i));
        }

        ExecutorService executor = Executors.newFixedThreadPool(100);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (String token : tokens) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return holdStatus(token, fixture.gameId(), seatId);
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get());
            }
            assertThat(statuses.stream().filter(status -> status == 201).count()).isEqualTo(1);
            assertThat(statuses.stream().filter(status -> status == 409).count()).isEqualTo(99);
        } finally {
            executor.shutdownNow();
        }

        assertThat(reservationRepository.findByGameSeatIdAndStatusIn(
                gameSeatRepository.findByGameIdAndSeatId(fixture.gameId(), seatId).orElseThrow().getId(),
                List.of(ReservationStatus.HELD, ReservationStatus.CONFIRMED)
        )).isPresent();
        assertThat(gameSeatRepository.findByGameIdAndSeatId(fixture.gameId(), seatId).orElseThrow().getStatus())
                .isEqualTo(GameSeatStatus.HELD);
    }

    @Test
    void allowsOnlyOneHoldWhenSameUserRequestsTwoSeatsConcurrently() throws Exception {
        Fixture fixture = salesOpenFixture("동일사용자");
        String token = userToken("same-user");
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Integer> first = executor.submit(() -> {
                start.await();
                return holdStatus(token, fixture.gameId(), fixture.saleSeatIds().get(0));
            });
            Future<Integer> second = executor.submit(() -> {
                start.await();
                return holdStatus(token, fixture.gameId(), fixture.saleSeatIds().get(1));
            });
            start.countDown();
            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(201, 409);
        } finally {
            executor.shutdownNow();
        }
        assertThat(reservationRepository.findAll().stream()
                .filter(reservation -> reservation.getGameId().equals(fixture.gameId()))
                .filter(reservation -> reservation.getStatus() == ReservationStatus.HELD)
                .count()).isEqualTo(1);
    }

    @Test
    void allowsIndependentHoldsOnDifferentSeats() {
        Fixture fixture = salesOpenFixture("독립");
        HoldResponse first = hold(userToken("ind-a"), fixture.gameId(), fixture.saleSeatIds().get(0));
        HoldResponse second = hold(userToken("ind-b"), fixture.gameId(), fixture.saleSeatIds().get(1));

        assertThat(first.reservationId()).isNotEqualTo(second.reservationId());
        assertThat(gameSeatRepository.findByGameIdAndSeatId(fixture.gameId(), fixture.saleSeatIds().get(0))
                .orElseThrow().getStatus()).isEqualTo(GameSeatStatus.HELD);
        assertThat(gameSeatRepository.findByGameIdAndSeatId(fixture.gameId(), fixture.saleSeatIds().get(1))
                .orElseThrow().getStatus()).isEqualTo(GameSeatStatus.HELD);
    }

    @Test
    void rejectsAdditionalHoldAndConfirmedReservation() {
        Fixture fixture = salesOpenFixture("추가거부");
        String token = userToken("owner");
        hold(token, fixture.gameId(), fixture.saleSeatIds().get(0));
        assertError(holdError(token, fixture.gameId(), fixture.saleSeatIds().get(1)),
                HttpStatus.CONFLICT, "ACTIVE_HOLD_EXISTS");

        Fixture confirmed = salesOpenFixture("확정");
        String confirmedToken = userToken("confirmed");
        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM users WHERE email = ?",
                Long.class,
                emailOf(confirmedToken)
        );
        GameSeat soldSeat = gameSeatRepository.findByGameIdAndSeatId(confirmed.gameId(), confirmed.saleSeatIds().get(0))
                .orElseThrow();
        soldSeat.updateStatus(GameSeatStatus.SOLD);
        gameSeatRepository.saveAndFlush(soldSeat);
        jdbcTemplate.update("""
                INSERT INTO reservations (
                    user_id, game_id, game_seat_id, price_snapshot, status,
                    held_at, hold_expires_at, confirmed_at, created_at
                ) VALUES (?, ?, ?, 12000, 'CONFIRMED', clock_timestamp(), clock_timestamp() + interval '5 minutes',
                          clock_timestamp(), clock_timestamp())
                """, userId, confirmed.gameId(), soldSeat.getId());

        assertError(holdError(confirmedToken, confirmed.gameId(), confirmed.saleSeatIds().get(1)),
                HttpStatus.CONFLICT, "CONFIRMED_RESERVATION_EXISTS");
    }

    @Test
    void reholdsAfterOwnExpiryAndAfterAnotherUsersExpiredHold() {
        Fixture fixture = salesOpenFixture("만료재선점");
        String owner = userToken("expire-owner");
        HoldResponse first = hold(owner, fixture.gameId(), fixture.saleSeatIds().get(0));
        expireHold(first.reservationId());

        HoldResponse again = hold(owner, fixture.gameId(), fixture.saleSeatIds().get(1));
        assertThat(again.status()).isEqualTo(ReservationStatus.HELD);
        assertThat(reservationRepository.findById(first.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.EXPIRED);

        String other = userToken("expire-other");
        HoldResponse otherHold = hold(other, fixture.gameId(), fixture.saleSeatIds().get(2));
        expireHold(otherHold.reservationId());
        HoldResponse stolen = hold(userToken("expire-taker"), fixture.gameId(), fixture.saleSeatIds().get(2));
        assertThat(stolen.status()).isEqualTo(ReservationStatus.HELD);
        assertThat(reservationRepository.findById(otherHold.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.EXPIRED);
        assertThat(gameSeatRepository.findByGameIdAndSeatId(fixture.gameId(), fixture.saleSeatIds().get(2))
                .orElseThrow().getStatus()).isEqualTo(GameSeatStatus.HELD);
    }

    @Test
    void lazyExpiryAndSchedulerCanRunTogether() throws Exception {
        Fixture fixture = salesOpenFixture("스케줄러");
        HoldResponse held = hold(userToken("lazy-owner"), fixture.gameId(), fixture.saleSeatIds().get(0));
        expireHold(held.reservationId());
        String taker = userToken("lazy-taker");

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Integer> scheduler = executor.submit(() -> {
                start.await();
                holdExpirationService.expireDueHolds();
                return 0;
            });
            Future<Integer> lazy = executor.submit(() -> {
                start.await();
                return holdStatus(taker, fixture.gameId(), fixture.saleSeatIds().get(0));
            });
            start.countDown();
            scheduler.get();
            assertThat(lazy.get()).isEqualTo(201);
        } finally {
            executor.shutdownNow();
        }

        assertThat(reservationRepository.findById(held.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.EXPIRED);
        assertThat(gameSeatRepository.findByGameIdAndSeatId(fixture.gameId(), fixture.saleSeatIds().get(0))
                .orElseThrow().getStatus()).isEqualTo(GameSeatStatus.HELD);
        assertThat(reservationRepository.findAll().stream()
                .filter(reservation -> reservation.getGameId().equals(fixture.gameId()))
                .filter(reservation -> reservation.getStatus() == ReservationStatus.HELD)
                .count()).isEqualTo(1);
    }

    @Test
    void rollsBackReservationAndSeatTogetherOnTechnicalFailure() {
        Fixture fixture = salesOpenFixture("롤백");
        String token = userToken("rollback");
        Long seatId = fixture.saleSeatIds().get(0);
        probe.failNextRequest();

        try {
            hold(token, fixture.gameId(), seatId);
            throw new AssertionError("Expected server error");
        } catch (HttpServerErrorException ex) {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        }

        assertThat(gameSeatRepository.findByGameIdAndSeatId(fixture.gameId(), seatId).orElseThrow().getStatus())
                .isEqualTo(GameSeatStatus.AVAILABLE);
        assertThat(reservationRepository.findAll().stream()
                .noneMatch(reservation -> reservation.getGameId().equals(fixture.gameId()))).isTrue();
    }

    @Test
    void keepsReservationAndGameSeatStatusesAligned() {
        Fixture fixture = salesOpenFixture("정합");
        HoldResponse held = hold(userToken("align"), fixture.gameId(), fixture.saleSeatIds().get(0));
        GameSeat seat = gameSeatRepository.findById(held.gameSeatId()).orElseThrow();
        Reservation reservation = reservationRepository.findById(held.reservationId()).orElseThrow();
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.HELD);
        assertThat(seat.getStatus()).isEqualTo(GameSeatStatus.HELD);

        expireHold(held.reservationId());
        holdExpirationService.expireDueHolds();
        assertThat(reservationRepository.findById(held.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.EXPIRED);
        assertThat(gameSeatRepository.findById(held.gameSeatId()).orElseThrow().getStatus())
                .isEqualTo(GameSeatStatus.AVAILABLE);
    }

    @Test
    void blocksAnonymousHold() {
        Fixture fixture = salesOpenFixture("인증");
        try {
            client.post()
                    .uri("/api/v1/games/{gameId}/seats/{seatId}/holds", fixture.gameId(), fixture.saleSeatIds().get(0))
                    .retrieve()
                    .toBodilessEntity();
            throw new AssertionError("Expected 401");
        } catch (HttpClientErrorException ex) {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
    }

    private Fixture salesOpenFixture(String label) {
        Catalog catalog = catalog(label, 5);
        Instant startsAt = databaseNow().atZone(KST).plusDays(3).withHour(18).withMinute(30).withSecond(0).withNano(0).toInstant();
        Game game = saveGameWithSaleSeats(catalog, startsAt);
        assertThat(game.getSalesStartsAt()).isBefore(databaseNow());
        assertThat(game.getStartsAt()).isAfter(databaseNow());
        return catalog.withGame(game.getId());
    }

    private Fixture registeredFutureFixture(String label) {
        Catalog catalog = catalog(label, 3);
        Instant startsAt = databaseNow().atZone(KST).plusDays(12).withHour(18).withMinute(30).withSecond(0).withNano(0).toInstant();
        GameResponse created = client.post()
                .uri("/api/v1/admin/games")
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateGameRequest(
                        catalog.homeTeamId(),
                        catalog.awayTeamId(),
                        catalog.stadiumId(),
                        startsAt,
                        List.of(new SectionPriceRequest(catalog.saleSectionId(), 12_000))
                ))
                .retrieve()
                .body(GameResponse.class);
        assertThat(created).isNotNull();
        assertThat(created.salesStartsAt()).isAfter(databaseNow());
        return catalog.withGame(created.id());
    }

    private Fixture startedFixture(String label) {
        Catalog catalog = catalog(label, 3);
        Instant startsAt = databaseNow().atZone(KST).minusDays(1).withHour(18).withMinute(30).withSecond(0).withNano(0).toInstant();
        Game game = saveGameWithSaleSeats(catalog, startsAt);
        return catalog.withGame(game.getId());
    }

    private Catalog catalog(String label, int saleSeatCount) {
        String suffix = label + "-" + UUID.randomUUID().toString().substring(0, 8);
        Long stadiumId = createStadium("선점장-" + suffix);
        Long saleSectionId = createSection(stadiumId, "S01", "판매 구역");
        Long offSaleSectionId = createSection(stadiumId, "S02", "미판매 구역");
        registerSeats(stadiumId, "S01", "A", 1, saleSeatCount);
        registerSeats(stadiumId, "S02", "A", 1, 1);
        Long homeTeamId = createTeam("선점홈-" + suffix);
        Long awayTeamId = createTeam("선정원정-" + suffix);
        assignHome(homeTeamId, stadiumId);
        List<Long> saleSeatIds = seatRepository.findAllBySectionIdOrderByRowLabelAscSeatNumberAsc(saleSectionId)
                .stream()
                .map(Seat::getId)
                .toList();
        Long offSaleSeatId = seatRepository.findAllBySectionIdOrderByRowLabelAscSeatNumberAsc(offSaleSectionId)
                .get(0)
                .getId();
        return new Catalog(stadiumId, saleSectionId, homeTeamId, awayTeamId, saleSeatIds, offSaleSeatId);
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

    private void expireHold(Long reservationId) {
        jdbcTemplate.update("""
                UPDATE reservations
                SET held_at = clock_timestamp() - interval '6 minutes',
                    hold_expires_at = clock_timestamp() - interval '1 minute'
                WHERE id = ?
                """, reservationId);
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

    private HttpClientErrorException holdError(String token, Long gameId, Long seatId) {
        try {
            hold(token, gameId, seatId);
            throw new AssertionError("Expected client error");
        } catch (HttpClientErrorException ex) {
            return ex;
        }
    }

    private int holdStatus(String token, Long gameId, Long seatId) {
        try {
            return client.post()
                    .uri("/api/v1/games/{gameId}/seats/{seatId}/holds", gameId, seatId)
                    .header(HttpHeaders.AUTHORIZATION, bearer(token))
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

    private String emailOf(String token) {
        return client.get()
                .uri("/api/v1/auth/me")
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .retrieve()
                .body(com.baseball.ticket.auth.dto.MeResponse.class)
                .email();
    }

    private void assertError(HttpClientErrorException error, HttpStatus status, String code) {
        assertThat(error.getStatusCode()).isEqualTo(status);
        assertThat(error.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo(code);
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

    private String login(String email, String password) {
        return client.post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest(email, password))
                .retrieve()
                .body(TokenResponse.class)
                .accessToken();
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }

    private record Catalog(
            Long stadiumId,
            Long saleSectionId,
            Long homeTeamId,
            Long awayTeamId,
            List<Long> saleSeatIds,
            Long offSaleSeatId
    ) {
        private Fixture withGame(Long gameId) {
            return new Fixture(gameId, saleSeatIds, offSaleSeatId);
        }
    }

    private record Fixture(Long gameId, List<Long> saleSeatIds, Long offSaleSeatId) {
    }
}
