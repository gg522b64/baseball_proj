package com.baseball.ticket.stadium;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.ZoneId;
import java.time.ZonedDateTime;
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
import com.baseball.ticket.seat.SeatRepository;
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
import org.springframework.http.ResponseEntity;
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
                "app.admin.seed.email=catalog-admin@example.com",
                "app.admin.seed.password=CatalogAdmin123!"
        }
)
@Testcontainers(disabledWithoutDocker = true)
class TeamStadiumSectionIT {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final ParameterizedTypeReference<List<TeamResponse>> TEAM_LIST =
            new ParameterizedTypeReference<>() {
            };
    private static final ParameterizedTypeReference<List<StadiumResponse>> STADIUM_LIST =
            new ParameterizedTypeReference<>() {
            };
    private static final ParameterizedTypeReference<List<SectionResponse>> SECTION_LIST =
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
    private SeatRepository seatRepository;

    private RestClient client;
    private String adminToken;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        IntegrationTestContainers.register(registry, POSTGRES, REDIS, KAFKA);
    }

    @BeforeEach
    void setUp() {
        this.client = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .build();
        this.adminToken = login("catalog-admin@example.com", "CatalogAdmin123!");
    }

    @Test
    void adminRegistersAndReadsTeamsStadiumsAndSections() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        StadiumResponse stadium = createStadium("테스트구장-" + suffix, "서울", 25_000);
        TeamResponse team = createTeam("테스트구단-" + suffix);

        assertThat(team.homeStadiumId()).isNull();
        assertThat(stadium.referenceCapacity()).isEqualTo(25_000);

        TeamResponse assigned = assignHome(team.id(), stadium.id());
        assertThat(assigned.homeStadiumId()).isEqualTo(stadium.id());

        TeamResponse foundTeam = client.get()
                .uri("/api/v1/admin/teams/{id}", team.id())
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .retrieve()
                .body(TeamResponse.class);
        assertThat(foundTeam).isNotNull();
        assertThat(foundTeam.name()).isEqualTo("테스트구단-" + suffix);
        assertThat(foundTeam.homeStadiumId()).isEqualTo(stadium.id());

        List<TeamResponse> teams = client.get()
                .uri("/api/v1/admin/teams")
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .retrieve()
                .body(TEAM_LIST);
        assertThat(teams).extracting(TeamResponse::id).contains(team.id());

        StadiumResponse foundStadium = client.get()
                .uri("/api/v1/admin/stadiums/{id}", stadium.id())
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .retrieve()
                .body(StadiumResponse.class);
        assertThat(foundStadium).isNotNull();
        assertThat(foundStadium.city()).isEqualTo("서울");
        assertThat(foundStadium.referenceCapacity()).isEqualTo(25_000);

        SectionResponse section = createSection(stadium.id(), "N01", "신규 구역");
        SectionResponse foundSection = client.get()
                .uri("/api/v1/admin/stadiums/{stadiumId}/sections/{sectionId}", stadium.id(), section.id())
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .retrieve()
                .body(SectionResponse.class);
        assertThat(foundSection).isNotNull();
        assertThat(foundSection.code()).isEqualTo("N01");
        assertThat(foundSection.stadiumId()).isEqualTo(stadium.id());

        List<SectionResponse> sections = client.get()
                .uri("/api/v1/admin/stadiums/{stadiumId}/sections", stadium.id())
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .retrieve()
                .body(SECTION_LIST);
        assertThat(sections).extracting(SectionResponse::code).containsExactly("N01");
    }

    @Test
    void rejectsDuplicatesInvalidInputAndMissingResources() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        createTeam("중복구단-" + suffix);
        HttpClientErrorException duplicateTeam = postExpectingError(
                "/api/v1/admin/teams",
                new CreateTeamRequest("  중복구단-" + suffix + "  ")
        );
        assertThat(duplicateTeam.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(duplicateTeam.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("DUPLICATE_TEAM");

        createStadium("중복구장-" + suffix, "부산", null);
        HttpClientErrorException duplicateStadium = postExpectingError(
                "/api/v1/admin/stadiums",
                new CreateStadiumRequest("중복구장-" + suffix, "부산", 10_000)
        );
        assertThat(duplicateStadium.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(duplicateStadium.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("DUPLICATE_STADIUM");

        StadiumResponse otherCity = createStadium("중복구장-" + suffix, "대구", null);
        assertThat(otherCity.city()).isEqualTo("대구");

        HttpClientErrorException invalidCapacity = postExpectingError(
                "/api/v1/admin/stadiums",
                new CreateStadiumRequest("용량오류-" + suffix, "인천", 0)
        );
        assertThat(invalidCapacity.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(invalidCapacity.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("INVALID_REQUEST");

        StadiumResponse jamsil = findStadium("서울 잠실야구장", "서울");
        List<SectionResponse> seeded = client.get()
                .uri("/api/v1/admin/stadiums/{stadiumId}/sections", jamsil.id())
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .retrieve()
                .body(SECTION_LIST);
        assertThat(seeded).extracting(SectionResponse::code)
                .contains("S01", "S02", "S03", "S04", "S05", "S06", "S07", "S08", "S09", "S10");

        HttpClientErrorException duplicateSection = postExpectingError(
                "/api/v1/admin/stadiums/" + jamsil.id() + "/sections",
                new CreateSectionRequest("S01", "중복 구역")
        );
        assertThat(duplicateSection.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(duplicateSection.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("DUPLICATE_SECTION");

        SectionResponse sameCodeOtherStadium = createSection(otherCity.id(), "S01", "다른 경기장 구역");
        assertThat(sameCodeOtherStadium.code()).isEqualTo("S01");
        assertThat(sameCodeOtherStadium.stadiumId()).isEqualTo(otherCity.id());

        HttpClientErrorException missingTeam = getExpectingError("/api/v1/admin/teams/999999999");
        assertThat(missingTeam.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(missingTeam.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("NOT_FOUND");

        HttpClientErrorException missingSection = getExpectingError(
                "/api/v1/admin/stadiums/" + jamsil.id() + "/sections/" + sameCodeOtherStadium.id()
        );
        assertThat(missingSection.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void sharesHomeStadiumAndAppliesFutureHomeGameRestriction() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        StadiumResponse shared = createStadium("공동구장-" + suffix, "서울", 30_000);
        StadiumResponse alternate = createStadium("대체구장-" + suffix, "서울", 20_000);
        TeamResponse first = createTeam("공동구단A-" + suffix);
        TeamResponse second = createTeam("공동구단B-" + suffix);

        assertThat(assignHome(first.id(), shared.id()).homeStadiumId()).isEqualTo(shared.id());
        assertThat(assignHome(second.id(), shared.id()).homeStadiumId()).isEqualTo(shared.id());

        saveGame(first.id(), second.id(), shared.id(), ZonedDateTime.now(KST).plusDays(30));

        HttpClientErrorException blocked = putExpectingError(
                "/api/v1/admin/teams/" + first.id() + "/home-stadium",
                new AssignHomeStadiumRequest(alternate.id())
        );
        assertThat(blocked.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(blocked.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("HOME_STADIUM_CHANGE_BLOCKED");

        TeamResponse unchanged = client.get()
                .uri("/api/v1/admin/teams/{id}", first.id())
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .retrieve()
                .body(TeamResponse.class);
        assertThat(unchanged.homeStadiumId()).isEqualTo(shared.id());

        TeamResponse sameAssignment = assignHome(first.id(), shared.id());
        assertThat(sameAssignment.homeStadiumId()).isEqualTo(shared.id());
    }

    @Test
    void allowsHomeStadiumChangeForPastHomeGameAndFutureAwayGame() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        StadiumResponse current = createStadium("현재구장-" + suffix, "대전", 15_000);
        StadiumResponse next = createStadium("변경구장-" + suffix, "대전", 16_000);
        StadiumResponse awayOnly = createStadium("원정구장-" + suffix, "광주", 17_000);
        TeamResponse home = createTeam("홈변경구단-" + suffix);
        TeamResponse opponent = createTeam("상대구단-" + suffix);
        assignHome(home.id(), current.id());
        assignHome(opponent.id(), awayOnly.id());

        Game pastHomeGame = saveGame(home.id(), opponent.id(), current.id(), ZonedDateTime.now(KST).minusDays(30));
        TeamResponse changed = assignHome(home.id(), next.id());
        assertThat(changed.homeStadiumId()).isEqualTo(next.id());
        assertThat(gameRepository.findById(pastHomeGame.getId()).orElseThrow().getStadiumId())
                .isEqualTo(current.id());

        saveGame(opponent.id(), home.id(), awayOnly.id(), ZonedDateTime.now(KST).plusDays(40));
        TeamResponse afterAwayGame = assignHome(home.id(), current.id());
        assertThat(afterAwayGame.homeStadiumId()).isEqualTo(current.id());
    }

    @Test
    void referenceCapacityDoesNotCreateVirtualSeats() {
        long seatsBefore = seatRepository.count();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        StadiumResponse stadium = createStadium("기준수용-" + suffix, "수원", 184_278);

        assertThat(stadium.referenceCapacity()).isEqualTo(184_278);
        assertThat(seatRepository.count()).isEqualTo(seatsBefore);
        List<SectionResponse> sections = client.get()
                .uri("/api/v1/admin/stadiums/{stadiumId}/sections", stadium.id())
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .retrieve()
                .body(SECTION_LIST);
        assertThat(sections).isEmpty();
    }

    @Test
    void concurrentDuplicateTeamNameMapsToConflict() throws Exception {
        String name = "동시구단-" + UUID.randomUUID();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Integer> first = executor.submit(() -> postTeamStatusAfter(start, name));
            Future<Integer> second = executor.submit(() -> postTeamStatusAfter(start, name));
            start.countDown();
            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(201, 409);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void userAndAnonymousCannotCallAdminCatalog() {
        String email = "catalog-user-" + UUID.randomUUID() + "@example.com";
        client.post()
                .uri("/api/v1/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new SignupRequest(email, "UserPass123!"))
                .retrieve()
                .toBodilessEntity();
        String userToken = login(email, "UserPass123!");

        HttpClientErrorException forbidden = postExpectingError(
                userToken,
                "/api/v1/admin/teams",
                new CreateTeamRequest("권한없는구단")
        );
        assertThat(forbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(forbidden.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("FORBIDDEN");

        try {
            client.get().uri("/api/v1/admin/stadiums").retrieve().toBodilessEntity();
            throw new AssertionError("Expected 401 Unauthorized");
        } catch (HttpClientErrorException ex) {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(ex.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("UNAUTHORIZED");
        }
    }

    private StadiumResponse findStadium(String name, String city) {
        List<StadiumResponse> stadiums = client.get()
                .uri("/api/v1/admin/stadiums")
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .retrieve()
                .body(STADIUM_LIST);
        return stadiums.stream()
                .filter(stadium -> name.equals(stadium.name()) && city.equals(stadium.city()))
                .findFirst()
                .orElseThrow();
    }

    private TeamResponse createTeam(String name) {
        return client.post()
                .uri("/api/v1/admin/teams")
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateTeamRequest(name))
                .retrieve()
                .body(TeamResponse.class);
    }

    private StadiumResponse createStadium(String name, String city, Integer referenceCapacity) {
        return client.post()
                .uri("/api/v1/admin/stadiums")
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateStadiumRequest(name, city, referenceCapacity))
                .retrieve()
                .body(StadiumResponse.class);
    }

    private SectionResponse createSection(Long stadiumId, String code, String name) {
        return client.post()
                .uri("/api/v1/admin/stadiums/{stadiumId}/sections", stadiumId)
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateSectionRequest(code, name))
                .retrieve()
                .body(SectionResponse.class);
    }

    private TeamResponse assignHome(Long teamId, Long stadiumId) {
        return client.put()
                .uri("/api/v1/admin/teams/{teamId}/home-stadium", teamId)
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new AssignHomeStadiumRequest(stadiumId))
                .retrieve()
                .body(TeamResponse.class);
    }

    private Game saveGame(Long homeTeamId, Long awayTeamId, Long stadiumId, ZonedDateTime startsAtKst) {
        return gameRepository.saveAndFlush(new Game(
                homeTeamId,
                awayTeamId,
                stadiumId,
                startsAtKst.toInstant(),
                startsAtKst.toLocalDate().minusDays(7).atStartOfDay(KST).toInstant()
        ));
    }

    private int postTeamStatusAfter(CountDownLatch start, String name) throws InterruptedException {
        start.await();
        try {
            ResponseEntity<TeamResponse> response = client.post()
                    .uri("/api/v1/admin/teams")
                    .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new CreateTeamRequest(name))
                    .retrieve()
                    .toEntity(TeamResponse.class);
            return response.getStatusCode().value();
        } catch (HttpClientErrorException ex) {
            return ex.getStatusCode().value();
        }
    }

    private HttpClientErrorException postExpectingError(String path, Object body) {
        return postExpectingError(adminToken, path, body);
    }

    private HttpClientErrorException postExpectingError(String token, String path, Object body) {
        try {
            client.post()
                    .uri(path)
                    .header(HttpHeaders.AUTHORIZATION, bearer(token))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
            throw new AssertionError("Expected client error for POST " + path);
        } catch (HttpClientErrorException ex) {
            return ex;
        }
    }

    private HttpClientErrorException putExpectingError(String path, Object body) {
        try {
            client.put()
                    .uri(path)
                    .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
            throw new AssertionError("Expected client error for PUT " + path);
        } catch (HttpClientErrorException ex) {
            return ex;
        }
    }

    private HttpClientErrorException getExpectingError(String path) {
        try {
            client.get()
                    .uri(path)
                    .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                    .retrieve()
                    .toBodilessEntity();
            throw new AssertionError("Expected client error for GET " + path);
        } catch (HttpClientErrorException ex) {
            return ex;
        }
    }

    private String login(String email, String password) {
        TokenResponse token = client.post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest(email, password))
                .retrieve()
                .body(TokenResponse.class);
        assertThat(token).isNotNull();
        return token.accessToken();
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }
}
