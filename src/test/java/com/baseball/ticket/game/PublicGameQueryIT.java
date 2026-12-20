package com.baseball.ticket.game;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.baseball.ticket.auth.dto.LoginRequest;
import com.baseball.ticket.auth.dto.SignupRequest;
import com.baseball.ticket.auth.dto.TokenResponse;
import com.baseball.ticket.game.dto.CreateGameRequest;
import com.baseball.ticket.game.dto.GameResponse;
import com.baseball.ticket.game.dto.GameSeatResponse;
import com.baseball.ticket.game.dto.PublicGameResponse;
import com.baseball.ticket.game.dto.SectionPriceRequest;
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
                "app.admin.seed.email=public-game-admin@example.com",
                "app.admin.seed.password=PublicGameAdmin123!"
        }
)
@Testcontainers(disabledWithoutDocker = true)
class PublicGameQueryIT {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final ParameterizedTypeReference<List<PublicGameResponse>> PUBLIC_GAMES = new ParameterizedTypeReference<>() {
    };
    private static final ParameterizedTypeReference<List<GameSeatResponse>> SEATS = new ParameterizedTypeReference<>() {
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
        adminToken = login("public-game-admin@example.com", "PublicGameAdmin123!");
    }

    @Test
    void anonymousUsersCanReadPublicGamesAndSeats() {
        Fixture fixture = fixture("공개");
        GameResponse created = registerOpenGame(fixture);

        List<PublicGameResponse> games = client.get()
                .uri("/api/v1/games")
                .retrieve()
                .body(PUBLIC_GAMES);
        assertThat(games).extracting(PublicGameResponse::id).contains(created.id());

        PublicGameResponse detail = client.get()
                .uri("/api/v1/games/{gameId}", created.id())
                .retrieve()
                .body(PublicGameResponse.class);
        assertThat(detail).isNotNull();
        assertThat(detail.homeTeamName()).isEqualTo(fixture.homeTeamName());
        assertThat(detail.awayTeamName()).isEqualTo(fixture.awayTeamName());
        assertThat(detail.stadiumName()).isEqualTo(fixture.stadiumName());
        assertThat(detail.sectionPrices()).singleElement().satisfies(price -> {
            assertThat(price.sectionId()).isEqualTo(fixture.saleSectionId());
            assertThat(price.sectionCode()).isEqualTo("S01");
            assertThat(price.price()).isEqualTo(12_000);
        });

        List<GameSeatResponse> seats = publicSeats(created.id(), null);
        assertThat(seats).hasSize(4);
        assertThat(seats.stream().filter(GameSeatResponse::onSale)).hasSize(3)
                .allMatch(seat -> seat.price() == 12_000 && "AVAILABLE".equals(seat.gameSeatStatus()) && !seat.reservable());
        assertThat(seats.stream().filter(seat -> !seat.onSale())).hasSize(1)
                .allMatch(seat -> seat.price() == null && seat.gameSeatStatus() == null && !seat.reservable());

        List<GameSeatResponse> saleSection = publicSeats(created.id(), fixture.saleSectionId());
        assertThat(saleSection).hasSize(3).allMatch(GameSeatResponse::onSale);
    }

    @Test
    void hidesPersonalAndAdminOnlyFields() {
        Fixture fixture = fixture("비공개필드");
        GameResponse created = registerOpenGame(fixture);
        String otherEmail = "other-" + UUID.randomUUID() + "@example.com";
        signup(otherEmail, "UserPass123!");

        String listJson = client.get().uri("/api/v1/games").retrieve().body(String.class);
        String detailJson = client.get().uri("/api/v1/games/{gameId}", created.id()).retrieve().body(String.class);
        String seatsJson = client.get().uri("/api/v1/games/{gameId}/seats", created.id()).retrieve().body(String.class);

        for (String json : List.of(listJson, detailJson, seatsJson)) {
            assertThat(json).doesNotContain(otherEmail);
            assertThat(json).doesNotContain("password");
            assertThat(json).doesNotContain("userId");
            assertThat(json).doesNotContain("createdAt");
            assertThat(json).doesNotContain("reservation");
        }
    }

    @Test
    void marksSeatsUnreservableBeforeSalesStartAndAfterGameStart() {
        Fixture beforeSales = fixture("판매전");
        GameResponse openGame = registerOpenGame(beforeSales);
        assertThat(openGame.salesStartsAt()).isAfter(databaseNow());
        assertThat(publicSeats(openGame.id(), beforeSales.saleSectionId()))
                .isNotEmpty()
                .allMatch(seat -> "AVAILABLE".equals(seat.gameSeatStatus()) && !seat.reservable());

        Fixture started = fixture("시작후");
        Instant pastStart = databaseNow().atZone(KST).minusDays(1).withHour(18).withMinute(30).withSecond(0).withNano(0).toInstant();
        Game startedGame = saveGameWithSaleSeats(started, pastStart);
        assertThat(startedGame.getStartsAt()).isBefore(databaseNow());
        assertThat(publicSeats(startedGame.getId(), started.saleSectionId()))
                .isNotEmpty()
                .allMatch(seat -> "AVAILABLE".equals(seat.gameSeatStatus()) && !seat.reservable());
    }

    @Test
    void distinguishesSeatStatusFromReservableDuringSalesWindow() {
        Fixture fixture = fixture("상태");
        Instant startsAt = databaseNow().atZone(KST).plusDays(3).withHour(18).withMinute(30).withSecond(0).withNano(0).toInstant();
        Game game = saveGameWithSaleSeats(fixture, startsAt);
        assertThat(game.getSalesStartsAt()).isBefore(databaseNow());
        assertThat(game.getStartsAt()).isAfter(databaseNow());

        List<Seat> saleSeats = seatRepository.findAllBySectionIdOrderByRowLabelAscSeatNumberAsc(fixture.saleSectionId());
        updateStatus(game.getId(), saleSeats.get(1).getId(), GameSeatStatus.HELD);
        updateStatus(game.getId(), saleSeats.get(2).getId(), GameSeatStatus.SOLD);

        List<GameSeatResponse> seats = publicSeats(game.getId(), fixture.saleSectionId());
        assertThat(seats).hasSize(3);
        assertThat(seats.get(0).gameSeatStatus()).isEqualTo("AVAILABLE");
        assertThat(seats.get(0).reservable()).isTrue();
        assertThat(seats.get(1).gameSeatStatus()).isEqualTo("HELD");
        assertThat(seats.get(1).reservable()).isFalse();
        assertThat(seats.get(2).gameSeatStatus()).isEqualTo("SOLD");
        assertThat(seats.get(2).reservable()).isFalse();

        GameSeat missing = gameSeatRepository.findByGameIdAndSeatId(game.getId(), saleSeats.get(0).getId()).orElseThrow();
        gameSeatRepository.delete(missing);
        gameSeatRepository.flush();
        GameSeatResponse withoutGameSeat = publicSeats(game.getId(), fixture.saleSectionId()).get(0);
        assertThat(withoutGameSeat.onSale()).isTrue();
        assertThat(withoutGameSeat.gameSeatStatus()).isNull();
        assertThat(withoutGameSeat.reservable()).isFalse();
    }

    @Test
    void keepsAdminGameApiRestricted() {
        String email = "public-user-" + UUID.randomUUID() + "@example.com";
        signup(email, "UserPass123!");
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

        List<PublicGameResponse> asUser = client.get()
                .uri("/api/v1/games")
                .header(HttpHeaders.AUTHORIZATION, bearer(userToken))
                .retrieve()
                .body(PUBLIC_GAMES);
        assertThat(asUser).isNotNull();
    }

    private Fixture fixture(String label) {
        String suffix = label + "-" + UUID.randomUUID().toString().substring(0, 8);
        String stadiumName = "공개장-" + suffix;
        Long stadiumId = createStadium(stadiumName);
        Long saleSectionId = createSection(stadiumId, "S01", "판매 구역");
        createSection(stadiumId, "S02", "미판매 구역");
        registerSeats(stadiumId, "S01", "A", 1, 3);
        registerSeats(stadiumId, "S02", "A", 1, 1);
        String homeTeamName = "공개홈-" + suffix;
        String awayTeamName = "공개원정-" + suffix;
        Long homeTeamId = createTeam(homeTeamName);
        Long awayTeamId = createTeam(awayTeamName);
        assignHome(homeTeamId, stadiumId);
        return new Fixture(stadiumId, stadiumName, saleSectionId, homeTeamId, homeTeamName, awayTeamId, awayTeamName);
    }

    private GameResponse registerOpenGame(Fixture fixture) {
        Instant startsAt = databaseNow().atZone(KST).plusDays(12).withHour(18).withMinute(30).withSecond(0).withNano(0).toInstant();
        GameResponse created = client.post()
                .uri("/api/v1/admin/games")
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateGameRequest(
                        fixture.homeTeamId(),
                        fixture.awayTeamId(),
                        fixture.stadiumId(),
                        startsAt,
                        List.of(new SectionPriceRequest(fixture.saleSectionId(), 12_000))
                ))
                .retrieve()
                .body(GameResponse.class);
        assertThat(created).isNotNull();
        return created;
    }

    private Game saveGameWithSaleSeats(Fixture fixture, Instant startsAt) {
        Game game = gameRepository.saveAndFlush(new Game(
                fixture.homeTeamId(),
                fixture.awayTeamId(),
                fixture.stadiumId(),
                startsAt,
                GameRegistrationService.salesStartsAt(startsAt)
        ));
        gameSectionPriceRepository.saveAndFlush(new GameSectionPrice(
                game.getId(),
                fixture.stadiumId(),
                fixture.saleSectionId(),
                12_000
        ));
        for (Seat seat : seatRepository.findAllBySectionIdOrderByRowLabelAscSeatNumberAsc(fixture.saleSectionId())) {
            gameSeatRepository.save(new GameSeat(game.getId(), fixture.saleSectionId(), seat.getId()));
        }
        gameSeatRepository.flush();
        return game;
    }

    private void updateStatus(Long gameId, Long seatId, GameSeatStatus status) {
        GameSeat gameSeat = gameSeatRepository.findByGameIdAndSeatId(gameId, seatId).orElseThrow();
        gameSeat.updateStatus(status);
        gameSeatRepository.saveAndFlush(gameSeat);
    }

    private List<GameSeatResponse> publicSeats(Long gameId, Long sectionId) {
        String uri = sectionId == null
                ? "/api/v1/games/" + gameId + "/seats"
                : "/api/v1/games/" + gameId + "/seats?sectionId=" + sectionId;
        return client.get().uri(uri).retrieve().body(SEATS);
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

    private void signup(String email, String password) {
        client.post()
                .uri("/api/v1/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new SignupRequest(email, password))
                .retrieve()
                .toBodilessEntity();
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
            String stadiumName,
            Long saleSectionId,
            Long homeTeamId,
            String homeTeamName,
            Long awayTeamId,
            String awayTeamName
    ) {
    }
}
