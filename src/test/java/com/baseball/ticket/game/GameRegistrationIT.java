package com.baseball.ticket.game;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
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
import com.baseball.ticket.game.dto.CreateGameRequest;
import com.baseball.ticket.game.dto.GameResponse;
import com.baseball.ticket.game.dto.GameSeatResponse;
import com.baseball.ticket.game.dto.SectionPriceRequest;
import com.baseball.ticket.seat.dto.BulkSeatRegistrationRequest;
import com.baseball.ticket.seat.dto.BulkSeatRegistrationResponse;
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
import org.springframework.core.ParameterizedTypeReference;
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
 * 판매 시작은 KST 자정으로 고정되므로, 검증 시각과 판매 시작이 정확히 같은 순간은
 * 테스트 실행 시각에 맞춰 재현하지 않는다. 허용·거부 사례는 실제 clock_timestamp()와 비교한다.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.admin.seed.enabled=true",
                "app.admin.seed.email=game-admin@example.com",
                "app.admin.seed.password=GameAdmin123!"
        }
)
@Testcontainers(disabledWithoutDocker = true)
class GameRegistrationIT {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final ParameterizedTypeReference<List<GameResponse>> GAME_LIST = new ParameterizedTypeReference<>() {
    };
    private static final ParameterizedTypeReference<List<GameSeatResponse>> SEAT_LIST = new ParameterizedTypeReference<>() {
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
    private GameSeatRepository gameSeatRepository;

    @Autowired
    private GameSectionPriceRepository gameSectionPriceRepository;

    @Autowired
    private GameRegistrationProbe probe;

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
        adminToken = login("game-admin@example.com", "GameAdmin123!");
    }

    @AfterEach
    void clearProbe() {
        probe.reset();
    }

    @Test
    void registersGameAndCreatesAvailableSeatsOnlyForSaleSections() {
        Fixture fixture = fixture("정상");
        Instant startsAt = openStartsAt();
        assertThat(GameRegistrationService.salesStartsAt(startsAt)).isAfter(databaseNow());

        GameResponse created = register(fixture, startsAt, List.of(new SectionPriceRequest(fixture.saleSectionId(), 12_000)));

        assertThat(created.salesStartsAt()).isEqualTo(GameRegistrationService.salesStartsAt(startsAt));
        assertThat(gameSeatRepository.countByGameId(created.id())).isEqualTo(3);
        assertThat(gameSeatRepository.findAllByGameIdAndSectionId(created.id(), fixture.saleSectionId()))
                .hasSize(3)
                .allMatch(seat -> seat.getStatus() == GameSeatStatus.AVAILABLE);
        assertThat(gameSeatRepository.findAllByGameIdAndSectionId(created.id(), fixture.offSaleSectionId())).isEmpty();

        GameResponse detail = client.get()
                .uri("/api/v1/admin/games/{gameId}", created.id())
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .retrieve()
                .body(GameResponse.class);
        assertThat(detail).isNotNull();
        assertThat(detail.sectionPrices()).hasSize(1);

        List<GameResponse> games = client.get()
                .uri("/api/v1/admin/games")
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .retrieve()
                .body(GAME_LIST);
        assertThat(games).extracting(GameResponse::id).contains(created.id());

        List<GameSeatResponse> seats = listSeats(created.id());
        assertThat(seats).hasSize(4);
        assertThat(seats.stream().filter(GameSeatResponse::onSale)).hasSize(3)
                .allMatch(seat -> "AVAILABLE".equals(seat.gameSeatStatus()) && !seat.reservable());
        assertThat(seats.stream().filter(seat -> !seat.onSale())).hasSize(1)
                .allMatch(seat -> seat.gameSeatStatus() == null && !seat.reservable());
    }

    @Test
    void rejectsInvalidGameRegistration() {
        Fixture fixture = fixture("실패");
        Instant openStart = openStartsAt();

        assertError(registerError(new CreateGameRequest(
                fixture.homeTeamId(), fixture.homeTeamId(), fixture.stadiumId(), openStart,
                List.of(new SectionPriceRequest(fixture.saleSectionId(), 10_000))
        )), HttpStatus.BAD_REQUEST, "GAME_TEAMS_MUST_DIFFER");

        assertError(registerError(new CreateGameRequest(
                fixture.homeTeamId(), fixture.awayTeamId(), fixture.otherStadiumId(), openStart,
                List.of(new SectionPriceRequest(fixture.saleSectionId(), 10_000))
        )), HttpStatus.BAD_REQUEST, "HOME_STADIUM_MISMATCH");

        assertError(registerError(new CreateGameRequest(
                fixture.homeTeamId(), fixture.awayTeamId(), fixture.stadiumId(), databaseNow().minusSeconds(60),
                List.of(new SectionPriceRequest(fixture.saleSectionId(), 10_000))
        )), HttpStatus.BAD_REQUEST, "GAME_START_NOT_FUTURE");

        Instant closedStart = closedStartsAt();
        assertThat(GameRegistrationService.salesStartsAt(closedStart)).isBefore(databaseNow());
        assertThat(closedStart).isAfter(databaseNow());
        assertError(registerError(new CreateGameRequest(
                fixture.homeTeamId(), fixture.awayTeamId(), fixture.stadiumId(), closedStart,
                List.of(new SectionPriceRequest(fixture.saleSectionId(), 10_000))
        )), HttpStatus.CONFLICT, "GAME_REGISTRATION_CLOSED");

        register(fixture, openStart, List.of(new SectionPriceRequest(fixture.saleSectionId(), 10_000)));
        assertError(registerError(new CreateGameRequest(
                fixture.homeTeamId(), fixture.awayTeamId(), fixture.stadiumId(), openStart,
                List.of(new SectionPriceRequest(fixture.saleSectionId(), 11_000))
        )), HttpStatus.CONFLICT, "DUPLICATE_GAME");

        HttpClientErrorException zeroPrice = postGameExpectingClientError(new CreateGameRequest(
                fixture.homeTeamId(), fixture.awayTeamId(), fixture.stadiumId(), openStart.plusSeconds(3600),
                List.of(new SectionPriceRequest(fixture.saleSectionId(), 0))
        ));
        assertThat(zeroPrice.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(zeroPrice.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("INVALID_REQUEST");

        HttpClientErrorException emptySections = postGameExpectingClientError(new CreateGameRequest(
                fixture.homeTeamId(), fixture.awayTeamId(), fixture.stadiumId(), openStart.plusSeconds(7200),
                List.of()
        ));
        assertThat(emptySections.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(emptySections.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("INVALID_REQUEST");

        Long foreignSectionId = createSection(fixture.otherStadiumId(), "S01", "다른 경기장 구역");
        assertError(registerError(new CreateGameRequest(
                fixture.homeTeamId(), fixture.awayTeamId(), fixture.stadiumId(), openStart.plusSeconds(10_800),
                List.of(new SectionPriceRequest(foreignSectionId, 10_000))
        )), HttpStatus.BAD_REQUEST, "INVALID_REQUEST");

        Long unassignedHomeId = createTeam("미지정홈-" + UUID.randomUUID().toString().substring(0, 8));
        assertError(registerError(new CreateGameRequest(
                unassignedHomeId, fixture.awayTeamId(), fixture.stadiumId(), openStart.plusSeconds(14_400),
                List.of(new SectionPriceRequest(fixture.saleSectionId(), 10_000))
        )), HttpStatus.BAD_REQUEST, "HOME_STADIUM_MISMATCH");
    }

    @Test
    void serializesHomeStadiumChangeAgainstGameRegistration() throws Exception {
        Fixture fixture = fixture("홈변경경합");
        Instant startsAt = openStartsAt();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Integer> change = executor.submit(() -> {
                start.await();
                return putHomeStatus(fixture.homeTeamId(), fixture.otherStadiumId());
            });
            Future<Integer> register = executor.submit(() -> {
                start.await();
                return postGameStatus(new CreateGameRequest(
                        fixture.homeTeamId(), fixture.awayTeamId(), fixture.stadiumId(), startsAt,
                        List.of(new SectionPriceRequest(fixture.saleSectionId(), 10_000))
                ));
            });
            start.countDown();
            int changeStatus = change.get();
            int registerStatus = register.get();
            assertThat(changeStatus == 200 && registerStatus == 201).isFalse();

            TeamResponse team = client.get()
                    .uri("/api/v1/admin/teams/{teamId}", fixture.homeTeamId())
                    .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                    .retrieve()
                    .body(TeamResponse.class);
            boolean gameExists = gameRepository.existsByStadiumIdAndStartsAt(fixture.stadiumId(), startsAt);
            if (registerStatus == 201) {
                assertThat(gameExists).isTrue();
                assertThat(team.homeStadiumId()).isEqualTo(fixture.stadiumId());
                assertThat(changeStatus).isEqualTo(409);
            } else {
                assertThat(changeStatus).isEqualTo(200);
                assertThat(team.homeStadiumId()).isEqualTo(fixture.otherStadiumId());
                assertThat(gameExists).isFalse();
                assertThat(registerStatus).isEqualTo(400);
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void serializesConcurrentDuplicateGameRegistration() throws Exception {
        Fixture fixture = fixture("중복경합");
        Instant startsAt = openStartsAt();
        CreateGameRequest request = new CreateGameRequest(
                fixture.homeTeamId(), fixture.awayTeamId(), fixture.stadiumId(), startsAt,
                List.of(new SectionPriceRequest(fixture.saleSectionId(), 10_000))
        );
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Integer> first = executor.submit(() -> {
                start.await();
                return postGameStatus(request);
            });
            Future<Integer> second = executor.submit(() -> {
                start.await();
                return postGameStatus(request);
            });
            start.countDown();
            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(201, 409);
            assertThat(gameRepository.existsByStadiumIdAndStartsAt(fixture.stadiumId(), startsAt)).isTrue();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void rollsBackGamePricesAndGameSeatsOnTechnicalFailure() {
        Fixture fixture = fixture("롤백");
        long gamesBefore = gameRepository.count();
        long gameSeatsBefore = gameSeatRepository.count();
        probe.failNextRequest();

        HttpServerErrorException error;
        try {
            register(fixture, openStartsAt(), List.of(new SectionPriceRequest(fixture.saleSectionId(), 10_000)));
            throw new AssertionError("Expected server error");
        } catch (HttpServerErrorException ex) {
            error = ex;
        }

        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(gameRepository.count()).isEqualTo(gamesBefore);
        assertThat(gameSeatRepository.count()).isEqualTo(gameSeatsBefore);
    }

    @Test
    void keepsGameSeatsConsistentWhenSeatRegistrationRacesGameRegistration() throws Exception {
        Fixture fixture = fixture("좌석경합");
        Instant startsAt = openStartsAt();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Integer> game = executor.submit(() -> {
                start.await();
                return postGameStatus(new CreateGameRequest(
                        fixture.homeTeamId(), fixture.awayTeamId(), fixture.stadiumId(), startsAt,
                        List.of(new SectionPriceRequest(fixture.saleSectionId(), 10_000))
                ));
            });
            Future<Integer> seats = executor.submit(() -> {
                start.await();
                return postSeatsStatus(fixture.stadiumId(), "S01", "B", 1, 1);
            });
            start.countDown();
            assertThat(game.get()).isEqualTo(201);
            assertThat(seats.get()).isEqualTo(200);
        } finally {
            executor.shutdownNow();
        }

        Game saved = gameRepository.findAll().stream()
                .filter(item -> item.getStadiumId().equals(fixture.stadiumId()) && item.getStartsAt().equals(startsAt))
                .findFirst()
                .orElseThrow();
        long physicalSaleSeats = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM seats WHERE section_id = ?",
                Long.class,
                fixture.saleSectionId()
        );
        assertThat(physicalSaleSeats).isEqualTo(4);
        assertThat(gameSeatRepository.countByGameId(saved.getId())).isEqualTo(4);
        assertThat(gameSeatRepository.findAllByGameIdAndSectionId(saved.getId(), fixture.offSaleSectionId())).isEmpty();
    }

    @Test
    void supplementsNewSeatsOnlyBeforeSalesStart() {
        Fixture open = fixture("판매전보충");
        GameResponse openGame = register(open, openStartsAt(), List.of(new SectionPriceRequest(open.saleSectionId(), 10_000)));
        BulkSeatRegistrationResponse supplemented = registerSeats(open.stadiumId(), "S01", "C", 1, 1);
        assertThat(supplemented.successCount()).isEqualTo(1);
        assertThat(gameSeatRepository.countByGameId(openGame.id())).isEqualTo(4);

        Fixture closed = fixture("판매후보충");
        Instant pastStart = databaseNow().atZone(KST).minusDays(20).withHour(18).withMinute(30).withSecond(0).withNano(0).toInstant();
        Game pastGame = gameRepository.saveAndFlush(new Game(
                closed.homeTeamId(),
                closed.awayTeamId(),
                closed.stadiumId(),
                pastStart,
                GameRegistrationService.salesStartsAt(pastStart)
        ));
        gameSectionPriceRepository.saveAndFlush(new GameSectionPrice(
                pastGame.getId(),
                closed.stadiumId(),
                closed.saleSectionId(),
                10_000
        ));
        assertThat(pastGame.getSalesStartsAt()).isBefore(databaseNow());
        registerSeats(closed.stadiumId(), "S01", "C", 1, 1);
        assertThat(gameSeatRepository.countByGameId(pastGame.getId())).isZero();

        List<GameSeatResponse> closedSeats = listSeats(pastGame.getId());
        assertThat(closedSeats.stream().filter(seat -> "S01".equals(seat.sectionCode()) && seat.seatNumber() == 1 && "C".equals(seat.rowLabel())))
                .singleElement()
                .satisfies(seat -> {
                    assertThat(seat.onSale()).isTrue();
                    assertThat(seat.gameSeatStatus()).isNull();
                    assertThat(seat.reservable()).isFalse();
                });
    }

    @Test
    void blocksUsersAndAnonymousCallers() {
        String email = "game-user-" + UUID.randomUUID() + "@example.com";
        client.post()
                .uri("/api/v1/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new SignupRequest(email, "UserPass123!"))
                .retrieve()
                .toBodilessEntity();
        String userToken = login(email, "UserPass123!");

        try {
            client.get()
                    .uri("/api/v1/admin/games")
                    .header(HttpHeaders.AUTHORIZATION, bearer(userToken))
                    .retrieve()
                    .toBodilessEntity();
            throw new AssertionError("Expected 403");
        } catch (HttpClientErrorException ex) {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        }

        try {
            client.get().uri("/api/v1/admin/games").retrieve().toBodilessEntity();
            throw new AssertionError("Expected 401");
        } catch (HttpClientErrorException ex) {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
    }

    private Fixture fixture(String label) {
        String suffix = label + "-" + UUID.randomUUID().toString().substring(0, 8);
        Long stadiumId = createStadium("경기장-" + suffix);
        Long otherStadiumId = createStadium("대체장-" + suffix);
        Long saleSectionId = createSection(stadiumId, "S01", "판매 구역");
        Long offSaleSectionId = createSection(stadiumId, "S02", "미판매 구역");
        registerSeats(stadiumId, "S01", "A", 1, 3);
        registerSeats(stadiumId, "S02", "A", 1, 1);
        Long homeTeamId = createTeam("홈팀-" + suffix);
        Long awayTeamId = createTeam("원정팀-" + suffix);
        assignHome(homeTeamId, stadiumId);
        return new Fixture(stadiumId, otherStadiumId, saleSectionId, offSaleSectionId, homeTeamId, awayTeamId);
    }

    private Instant openStartsAt() {
        return databaseNow().atZone(KST).plusDays(12).withHour(18).withMinute(30).withSecond(0).withNano(0).toInstant();
    }

    private Instant closedStartsAt() {
        return databaseNow().atZone(KST).plusDays(3).withHour(18).withMinute(30).withSecond(0).withNano(0).toInstant();
    }

    private GameResponse register(Fixture fixture, Instant startsAt, List<SectionPriceRequest> prices) {
        GameResponse response = client.post()
                .uri("/api/v1/admin/games")
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateGameRequest(fixture.homeTeamId(), fixture.awayTeamId(), fixture.stadiumId(), startsAt, prices))
                .retrieve()
                .body(GameResponse.class);
        assertThat(response).isNotNull();
        return response;
    }

    private HttpClientErrorException registerError(CreateGameRequest request) {
        return postGameExpectingClientError(request);
    }

    private HttpClientErrorException postGameExpectingClientError(CreateGameRequest request) {
        try {
            client.post()
                    .uri("/api/v1/admin/games")
                    .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .toBodilessEntity();
            throw new AssertionError("Expected client error");
        } catch (HttpClientErrorException ex) {
            return ex;
        }
    }

    private int postGameStatus(CreateGameRequest request) {
        try {
            return client.post()
                    .uri("/api/v1/admin/games")
                    .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .toBodilessEntity()
                    .getStatusCode()
                    .value();
        } catch (HttpClientErrorException ex) {
            return ex.getStatusCode().value();
        }
    }

    private int putHomeStatus(Long teamId, Long stadiumId) {
        try {
            return client.put()
                    .uri("/api/v1/admin/teams/{teamId}/home-stadium", teamId)
                    .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new AssignHomeStadiumRequest(stadiumId))
                    .retrieve()
                    .toBodilessEntity()
                    .getStatusCode()
                    .value();
        } catch (HttpClientErrorException ex) {
            return ex.getStatusCode().value();
        }
    }

    private int postSeatsStatus(Long stadiumId, String sectionCode, String row, int from, int to) {
        try {
            return client.post()
                    .uri("/api/v1/admin/stadiums/{stadiumId}/seat-registrations", stadiumId)
                    .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new BulkSeatRegistrationRequest(List.of(new SeatRangeRequest(sectionCode, row, from, to))))
                    .retrieve()
                    .toBodilessEntity()
                    .getStatusCode()
                    .value();
        } catch (HttpClientErrorException ex) {
            return ex.getStatusCode().value();
        }
    }

    private BulkSeatRegistrationResponse registerSeats(Long stadiumId, String sectionCode, String row, int from, int to) {
        return client.post()
                .uri("/api/v1/admin/stadiums/{stadiumId}/seat-registrations", stadiumId)
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new BulkSeatRegistrationRequest(List.of(new SeatRangeRequest(sectionCode, row, from, to))))
                .retrieve()
                .body(BulkSeatRegistrationResponse.class);
    }

    private List<GameSeatResponse> listSeats(Long gameId) {
        return client.get()
                .uri("/api/v1/admin/games/{gameId}/seats", gameId)
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .retrieve()
                .body(SEAT_LIST);
    }

    private Long createStadium(String name) {
        StadiumResponse created = client.post()
                .uri("/api/v1/admin/stadiums")
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateStadiumRequest(name, "서울", null))
                .retrieve()
                .body(StadiumResponse.class);
        return created.id();
    }

    private Long createSection(Long stadiumId, String code, String name) {
        SectionResponse created = client.post()
                .uri("/api/v1/admin/stadiums/{stadiumId}/sections", stadiumId)
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateSectionRequest(code, name))
                .retrieve()
                .body(SectionResponse.class);
        return created.id();
    }

    private Long createTeam(String name) {
        TeamResponse created = client.post()
                .uri("/api/v1/admin/teams")
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateTeamRequest(name))
                .retrieve()
                .body(TeamResponse.class);
        return created.id();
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

    private void assertError(HttpClientErrorException error, HttpStatus status, String code) {
        assertThat(error.getStatusCode()).isEqualTo(status);
        assertThat(error.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo(code);
    }

    private Instant databaseNow() {
        return jdbcTemplate.queryForObject("SELECT clock_timestamp()", (rs, rowNum) -> rs.getTimestamp(1).toInstant());
    }

    private String login(String email, String password) {
        TokenResponse token = client.post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest(email, password))
                .retrieve()
                .body(TokenResponse.class);
        return token.accessToken();
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }

    private record Fixture(
            Long stadiumId,
            Long otherStadiumId,
            Long saleSectionId,
            Long offSaleSectionId,
            Long homeTeamId,
            Long awayTeamId
    ) {
    }
}
