package com.baseball.ticket.seat;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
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
import com.baseball.ticket.game.GameSeatRepository;
import com.baseball.ticket.game.GameSectionPrice;
import com.baseball.ticket.game.GameSectionPriceRepository;
import com.baseball.ticket.seat.dto.BulkSeatRegistrationRequest;
import com.baseball.ticket.seat.dto.BulkSeatRegistrationResponse;
import com.baseball.ticket.seat.dto.SeatRangeRequest;
import com.baseball.ticket.seat.dto.SeatRegistrationFailureResponse;
import com.baseball.ticket.seat.dto.SeatRegistrationItemResponse;
import com.baseball.ticket.stadium.Section;
import com.baseball.ticket.stadium.SectionRepository;
import com.baseball.ticket.stadium.Stadium;
import com.baseball.ticket.stadium.StadiumRepository;
import com.baseball.ticket.stadium.dto.CreateSectionRequest;
import com.baseball.ticket.stadium.dto.CreateStadiumRequest;
import com.baseball.ticket.stadium.dto.SectionResponse;
import com.baseball.ticket.stadium.dto.StadiumResponse;
import com.baseball.ticket.support.IntegrationTestContainers;
import com.baseball.ticket.team.TeamRepository;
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
 * 판매 시작 시각과 검증 시각이 정확히 같은 자정 경계는 PostgreSQL CHECK가
 * sales_starts_at을 KST 자정으로 고정하므로, 테스트 실행 시각에 그 순간을 맞출 수 없다.
 * 미래·과거는 실제 clock_timestamp()와 비교해 배치한다.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.admin.seed.enabled=true",
                "app.admin.seed.email=seat-admin@example.com",
                "app.admin.seed.password=SeatAdmin123!"
        }
)
@Testcontainers(disabledWithoutDocker = true)
class SeatBulkRegistrationIT {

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
    private StadiumRepository stadiumRepository;

    @Autowired
    private SectionRepository sectionRepository;

    @Autowired
    private SeatRepository seatRepository;

    @Autowired
    private TeamRepository teamRepository;

    @Autowired
    private GameRepository gameRepository;

    @Autowired
    private GameSectionPriceRepository gameSectionPriceRepository;

    @Autowired
    private GameSeatRepository gameSeatRepository;

    @Autowired
    private SeatBulkRegistrationProbe probe;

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
        this.client = RestClient.builder().baseUrl("http://localhost:" + port).build();
        this.adminToken = login("seat-admin@example.com", "SeatAdmin123!");
    }

    @AfterEach
    void clearProbe() {
        probe.reset();
    }

    @Test
    void registersNewSeats() {
        StadiumContext stadium = newStadium("신규");
        Long sectionId = createSection(stadium.id(), "N01", "신규 구역");

        BulkSeatRegistrationResponse response = register(stadium.id(), List.of(range("N01", "A", 1, 2)));

        assertConsistent(response);
        assertThat(response.successCount()).isEqualTo(2);
        assertThat(response.duplicateCount()).isZero();
        assertThat(response.failureCount()).isZero();
        assertThat(response.limitQuantity()).isEqualTo(2);
        assertThat(response.seats()).extracting(SeatRegistrationItemResponse::outcome).containsOnly("SUCCESS");
        assertThat(seatCount(sectionId)).isEqualTo(2);
    }

    @Test
    void marksSeatsThatAlreadyExistAsDuplicates() {
        Stadium jamsil = stadiumRepository.findByNameAndCity("서울 잠실야구장", "서울").orElseThrow();
        Section seeded = sectionRepository.findByStadiumIdAndCode(jamsil.getId(), "S01").orElseThrow();
        int before = seatCount(seeded.getId());

        BulkSeatRegistrationResponse response = register(jamsil.getId(), List.of(range("S01", "A", 1, 1)));

        assertConsistent(response);
        assertThat(response.successCount()).isZero();
        assertThat(response.duplicateCount()).isEqualTo(1);
        assertThat(response.seats().get(0).reason()).isEqualTo("EXISTING_SEAT");
        assertThat(seatCount(seeded.getId())).isEqualTo(before);
    }

    @Test
    void marksLaterCopiesInsideTheRequestAsDuplicates() {
        StadiumContext stadium = newStadium("요청중복");
        createSection(stadium.id(), "N01", "신규 구역");

        BulkSeatRegistrationResponse response = register(stadium.id(), List.of(
                range("N01", "A", 1, 1),
                range("N01", "A", 1, 1)
        ));

        assertConsistent(response);
        assertThat(response.successCount()).isEqualTo(1);
        assertThat(response.duplicateCount()).isEqualTo(1);
        assertThat(response.seats()).extracting(SeatRegistrationItemResponse::reason)
                .containsExactly(null, "LATER_RANGE");
        assertThat(response.seats()).extracting(SeatRegistrationItemResponse::rangeIndex)
                .containsExactly(0, 1);
    }

    @Test
    void earlierRangeIndexWinsWhenSeatKeysCollide() {
        StadiumContext stadium = newStadium("우선순위");
        createSection(stadium.id(), "S01", "일번");
        createSection(stadium.id(), "S02", "이번");

        BulkSeatRegistrationResponse response = register(stadium.id(), List.of(
                range("S02", "B", 1, 1),
                range("S01", "A", 1, 1),
                range("S02", "B", 1, 1)
        ));

        assertConsistent(response);
        assertThat(response.seats()).extracting(SeatRegistrationItemResponse::sectionCode, SeatRegistrationItemResponse::rowLabel,
                        SeatRegistrationItemResponse::seatNumber, SeatRegistrationItemResponse::rangeIndex, SeatRegistrationItemResponse::outcome)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("S01", "A", 1, 1, "SUCCESS"),
                        org.assertj.core.groups.Tuple.tuple("S02", "B", 1, 0, "SUCCESS"),
                        org.assertj.core.groups.Tuple.tuple("S02", "B", 1, 2, "DUPLICATE")
                );
        assertThat(response.seats().get(2).reason()).isEqualTo("LATER_RANGE");
    }

    @Test
    void sortsResultsBySectionCodeThenRowThenSeatNumber() {
        StadiumContext stadium = newStadium("정렬");
        createSection(stadium.id(), "S01", "일번");
        createSection(stadium.id(), "S02", "이번");

        BulkSeatRegistrationResponse response = register(stadium.id(), List.of(
                range("S02", "B", 2, 2),
                range("S01", "A", 1, 1),
                range("S02", "A", 3, 3)
        ));

        assertThat(response.seats()).extracting(SeatRegistrationItemResponse::sectionCode, SeatRegistrationItemResponse::rowLabel,
                        SeatRegistrationItemResponse::seatNumber)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("S01", "A", 1),
                        org.assertj.core.groups.Tuple.tuple("S02", "A", 3),
                        org.assertj.core.groups.Tuple.tuple("S02", "B", 2)
                );
    }

    @Test
    void acceptsExactlyOneHundredSeats() {
        StadiumContext stadium = newStadium("백석");
        Long sectionId = createSection(stadium.id(), "N01", "신규 구역");

        BulkSeatRegistrationResponse response = register(stadium.id(), List.of(range("N01", "A", 1, 100)));

        assertConsistent(response);
        assertThat(response.successCount()).isEqualTo(100);
        assertThat(response.limitQuantity()).isEqualTo(100);
        assertThat(response.requestCount()).isEqualTo(100);
        assertThat(seatCount(sectionId)).isEqualTo(100);
    }

    @Test
    void rejectsOneHundredOneSeatsWithoutWriting() {
        StadiumContext stadium = newStadium("백일석");
        Long sectionId = createSection(stadium.id(), "N01", "신규 구역");
        long seatsBefore = seatRepository.count();
        long gameSeatsBefore = gameSeatRepository.count();

        HttpClientErrorException error = postExpectingClientError(stadium.id(), List.of(range("N01", "A", 1, 101)));

        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(error.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("SEAT_LIMIT_EXCEEDED");
        assertThat(seatCount(sectionId)).isZero();
        assertThat(seatRepository.count()).isEqualTo(seatsBefore);
        assertThat(gameSeatRepository.count()).isEqualTo(gameSeatsBefore);
    }

    @Test
    void countsOneFailurePerMissingSectionCode() {
        StadiumContext stadium = newStadium("없는구역");

        BulkSeatRegistrationResponse response = register(stadium.id(), List.of(
                range("S99", "A", 1, 5),
                range("S99", "A", 9, 8),
                range("S98", "A", 1, 2)
        ));

        assertConsistent(response);
        assertThat(response.failureCount()).isEqualTo(3);
        assertThat(response.limitQuantity()).isEqualTo(7);
        assertThat(response.failures()).extracting(SeatRegistrationFailureResponse::reason, SeatRegistrationFailureResponse::rangeIndex,
                        SeatRegistrationFailureResponse::sectionCode)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("SECTION_NOT_FOUND", 0, "S99"),
                        org.assertj.core.groups.Tuple.tuple("REVERSE_RANGE", 1, "S99"),
                        org.assertj.core.groups.Tuple.tuple("SECTION_NOT_FOUND", 2, "S98")
                );
        assertThat(response.successCount()).isZero();
    }

    @Test
    void countsOneFailurePerInvalidRange() {
        StadiumContext stadium = newStadium("잘못된범위");
        createSection(stadium.id(), "N01", "신규 구역");

        BulkSeatRegistrationResponse response = register(stadium.id(), List.of(
                range("N01", "A", 4, 1),
                range("N01", " ", 1, 4),
                range("N01", "A", 0, 2)
        ));

        assertConsistent(response);
        assertThat(response.failureCount()).isEqualTo(3);
        assertThat(response.successCount()).isZero();
        assertThat(response.limitQuantity()).isEqualTo(7);
        assertThat(response.failures()).extracting(SeatRegistrationFailureResponse::reason)
                .containsExactlyInAnyOrder("REVERSE_RANGE", "BLANK_ROW", "SEAT_NUMBER_BELOW_ONE");
        assertThat(response.failures()).allSatisfy(failure -> assertThat(failure.rangeIndex()).isBetween(0, 2));
    }

    @Test
    void includesCountableSeatsOfMissingSectionsInTheLimit() {
        StadiumContext allowed = newStadium("한도포함");
        Long allowedSection = createSection(allowed.id(), "N01", "신규 구역");
        BulkSeatRegistrationResponse accepted = register(allowed.id(), List.of(
                range("N01", "A", 1, 80),
                range("NONE", "A", 1, 20)
        ));
        assertConsistent(accepted);
        assertThat(accepted.limitQuantity()).isEqualTo(100);
        assertThat(accepted.successCount()).isEqualTo(80);
        assertThat(accepted.failureCount()).isEqualTo(1);
        assertThat(accepted.requestCount()).isEqualTo(81);
        assertThat(seatCount(allowedSection)).isEqualTo(80);

        StadiumContext rejected = newStadium("한도초과");
        Long rejectedSection = createSection(rejected.id(), "N01", "신규 구역");
        long seatsBefore = seatRepository.count();
        HttpClientErrorException error = postExpectingClientError(rejected.id(), List.of(
                range("N01", "A", 1, 81),
                range("NONE", "A", 1, 20)
        ));
        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(error.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("SEAT_LIMIT_EXCEEDED");
        assertThat(seatCount(rejectedSection)).isZero();
        assertThat(seatRepository.count()).isEqualTo(seatsBefore);
    }

    @Test
    void excludesReverseRangesFromTheLimit() {
        StadiumContext stadium = newStadium("역순");
        Long sectionId = createSection(stadium.id(), "N01", "신규 구역");

        BulkSeatRegistrationResponse response = register(stadium.id(), List.of(
                range("N01", "A", 1, 100),
                range("N01", "B", 10, 1)
        ));

        assertConsistent(response);
        assertThat(response.limitQuantity()).isEqualTo(100);
        assertThat(response.successCount()).isEqualTo(100);
        assertThat(response.failureCount()).isEqualTo(1);
        assertThat(response.requestCount()).isEqualTo(101);
        assertThat(response.failures().get(0).reason()).isEqualTo("REVERSE_RANGE");
        assertThat(seatCount(sectionId)).isEqualTo(100);
    }

    @Test
    void partiallySucceedsWhenValidDuplicatesAndFailuresAreMixed() {
        StadiumContext stadium = newStadium("부분성공");
        Long sectionId = createSection(stadium.id(), "N01", "신규 구역");
        register(stadium.id(), List.of(range("N01", "B", 1, 1)));

        BulkSeatRegistrationResponse response = register(stadium.id(), List.of(
                range("N01", "A", 1, 2),
                range("N01", "A", 2, 2),
                range("N01", "B", 1, 1),
                range("NONE", "A", 1, 3),
                range("N01", "C", 5, 1),
                range("N01", "", 1, 4)
        ));

        assertConsistent(response);
        assertThat(response.successCount()).isEqualTo(2);
        assertThat(response.duplicateCount()).isEqualTo(2);
        assertThat(response.failureCount()).isEqualTo(3);
        assertThat(response.requestCount()).isEqualTo(7);
        assertThat(response.limitQuantity()).isEqualTo(11);
        assertThat(seatCount(sectionId)).isEqualTo(3);
        assertThat(response.seats()).extracting(SeatRegistrationItemResponse::rowLabel, SeatRegistrationItemResponse::seatNumber,
                        SeatRegistrationItemResponse::outcome, SeatRegistrationItemResponse::rangeIndex)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("A", 1, "SUCCESS", 0),
                        org.assertj.core.groups.Tuple.tuple("A", 2, "SUCCESS", 0),
                        org.assertj.core.groups.Tuple.tuple("A", 2, "DUPLICATE", 1),
                        org.assertj.core.groups.Tuple.tuple("B", 1, "DUPLICATE", 2)
                );
    }

    @Test
    void keepsRequestCountSeparateFromLimitQuantity() {
        StadiumContext stadium = newStadium("건수분리");

        BulkSeatRegistrationResponse response = register(stadium.id(), List.of(range("NONE", "A", 1, 20)));

        assertConsistent(response);
        assertThat(response.limitQuantity()).isEqualTo(20);
        assertThat(response.requestCount()).isEqualTo(1);
        assertThat(response.failureCount()).isEqualTo(1);
        assertThat(response.successCount()).isZero();
    }

    @Test
    void supplementsOnlyNewSeatsOntoGamesBeforeSalesStart() {
        StadiumContext stadium = newStadium("판매전");
        Long sectionId = createSection(stadium.id(), "N01", "판매 구역");
        register(stadium.id(), List.of(range("N01", "A", 1, 1)));
        Game game = saveGame(stadium.id(), ZonedDateTime.now(KST).plusDays(40).withHour(18).withMinute(30).withSecond(0).withNano(0));
        gameSectionPriceRepository.saveAndFlush(new GameSectionPrice(game.getId(), stadium.id(), sectionId, 15_000));
        assertThat(game.getSalesStartsAt()).isAfter(databaseNow());

        BulkSeatRegistrationResponse response = register(stadium.id(), List.of(
                range("N01", "A", 1, 1),
                range("N01", "A", 2, 2)
        ));

        assertThat(response.successCount()).isEqualTo(1);
        assertThat(response.duplicateCount()).isEqualTo(1);
        assertThat(gameSeatRepository.countByGameId(game.getId())).isEqualTo(1);
        Seat created = seatRepository.findAllBySectionIdOrderByRowLabelAscSeatNumberAsc(sectionId).stream()
                .filter(seat -> seat.getSeatNumber() == 2)
                .findFirst()
                .orElseThrow();
        assertThat(gameSeatRepository.findByGameIdAndSeatId(game.getId(), created.getId())).isPresent();
    }

    @Test
    void doesNotSupplementGamesWhoseSalesHaveAlreadyStarted() {
        StadiumContext stadium = newStadium("판매후");
        Long sectionId = createSection(stadium.id(), "N01", "판매 구역");
        Game game = saveGame(stadium.id(), ZonedDateTime.now(KST).minusDays(40).withHour(18).withMinute(30).withSecond(0).withNano(0));
        gameSectionPriceRepository.saveAndFlush(new GameSectionPrice(game.getId(), stadium.id(), sectionId, 15_000));
        assertThat(game.getSalesStartsAt()).isBefore(databaseNow());

        BulkSeatRegistrationResponse response = register(stadium.id(), List.of(range("N01", "A", 1, 1)));

        assertThat(response.successCount()).isEqualTo(1);
        assertThat(seatCount(sectionId)).isEqualTo(1);
        assertThat(gameSeatRepository.countByGameId(game.getId())).isZero();
    }

    @Test
    void doesNotCreateGameSeatsForSectionsThatAreNotOnSale() {
        StadiumContext stadium = newStadium("미판매");
        Long onSale = createSection(stadium.id(), "N01", "판매 구역");
        Long offSale = createSection(stadium.id(), "N02", "미판매 구역");
        Game game = saveGame(stadium.id(), ZonedDateTime.now(KST).plusDays(45).withHour(18).withMinute(30).withSecond(0).withNano(0));
        gameSectionPriceRepository.saveAndFlush(new GameSectionPrice(game.getId(), stadium.id(), onSale, 15_000));

        BulkSeatRegistrationResponse response = register(stadium.id(), List.of(range("N02", "A", 1, 1)));

        assertThat(response.successCount()).isEqualTo(1);
        assertThat(seatCount(offSale)).isEqualTo(1);
        assertThat(gameSeatRepository.countByGameId(game.getId())).isZero();
    }

    @Test
    void serializesConcurrentRegistrationOfTheSameNewSeat() throws Exception {
        StadiumContext stadium = newStadium("동시");
        createSection(stadium.id(), "N01", "신규 구역");
        List<SeatRangeRequest> ranges = List.of(range("N01", "A", 7, 7));
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<BulkSeatRegistrationResponse> first = executor.submit(() -> registerAfter(start, stadium.id(), ranges));
            Future<BulkSeatRegistrationResponse> second = executor.submit(() -> registerAfter(start, stadium.id(), ranges));
            start.countDown();
            BulkSeatRegistrationResponse left = first.get();
            BulkSeatRegistrationResponse right = second.get();
            assertThat(List.of(left.successCount(), right.successCount())).containsExactlyInAnyOrder(1, 0);
            assertThat(List.of(left.duplicateCount(), right.duplicateCount())).containsExactlyInAnyOrder(0, 1);
            assertThat(seatRepository.findAllBySectionIdOrderByRowLabelAscSeatNumberAsc(
                    sectionRepository.findByStadiumIdAndCode(stadium.id(), "N01").orElseThrow().getId()
            )).hasSize(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void rollsBackSeatsAndGameSeatsTogetherWhenATechnicalFailureOccurs() {
        StadiumContext stadium = newStadium("롤백");
        Long sectionId = createSection(stadium.id(), "N01", "판매 구역");
        Game game = saveGame(stadium.id(), ZonedDateTime.now(KST).plusDays(50).withHour(18).withMinute(30).withSecond(0).withNano(0));
        gameSectionPriceRepository.saveAndFlush(new GameSectionPrice(game.getId(), stadium.id(), sectionId, 15_000));
        long seatsBefore = seatRepository.count();
        long gameSeatsBefore = gameSeatRepository.count();
        probe.failNextRequest();

        HttpServerErrorException error = postExpectingServerError(stadium.id(), List.of(range("N01", "A", 1, 2)));

        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(error.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("INTERNAL_ERROR");
        assertThat(seatRepository.count()).isEqualTo(seatsBefore);
        assertThat(gameSeatRepository.count()).isEqualTo(gameSeatsBefore);
        assertThat(seatCount(sectionId)).isZero();
        assertThat(gameSeatRepository.countByGameId(game.getId())).isZero();
    }

    @Test
    void blocksUsersAndAnonymousCallers() {
        String email = "seat-user-" + UUID.randomUUID() + "@example.com";
        client.post()
                .uri("/api/v1/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new SignupRequest(email, "UserPass123!"))
                .retrieve()
                .toBodilessEntity();
        String userToken = login(email, "UserPass123!");
        StadiumContext stadium = newStadium("권한");

        HttpClientErrorException forbidden = postExpectingClientError(
                userToken,
                stadium.id(),
                List.of(range("N01", "A", 1, 1))
        );
        assertThat(forbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(forbidden.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("FORBIDDEN");

        try {
            client.post()
                    .uri("/api/v1/admin/stadiums/{stadiumId}/seat-registrations", stadium.id())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new BulkSeatRegistrationRequest(List.of(range("N01", "A", 1, 1))))
                    .retrieve()
                    .toBodilessEntity();
            throw new AssertionError("Expected 401 Unauthorized");
        } catch (HttpClientErrorException ex) {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(ex.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("UNAUTHORIZED");
        }
    }

    private void assertConsistent(BulkSeatRegistrationResponse response) {
        assertThat(response.requestCount())
                .isEqualTo(response.successCount() + response.duplicateCount() + response.failureCount());
        assertThat(response.seats()).hasSize(response.successCount() + response.duplicateCount());
        assertThat(response.failures()).hasSize(response.failureCount());
    }

    private StadiumContext newStadium(String label) {
        String suffix = label + "-" + UUID.randomUUID().toString().substring(0, 8);
        StadiumResponse created = client.post()
                .uri("/api/v1/admin/stadiums")
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateStadiumRequest("좌석구장-" + suffix, "서울", null))
                .retrieve()
                .body(StadiumResponse.class);
        assertThat(created).isNotNull();
        return new StadiumContext(created.id());
    }

    private Long createSection(Long stadiumId, String code, String name) {
        SectionResponse created = client.post()
                .uri("/api/v1/admin/stadiums/{stadiumId}/sections", stadiumId)
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateSectionRequest(code, name))
                .retrieve()
                .body(SectionResponse.class);
        assertThat(created).isNotNull();
        return created.id();
    }

    private BulkSeatRegistrationResponse register(Long stadiumId, List<SeatRangeRequest> ranges) {
        return register(adminToken, stadiumId, ranges);
    }

    private BulkSeatRegistrationResponse register(String token, Long stadiumId, List<SeatRangeRequest> ranges) {
        BulkSeatRegistrationResponse response = client.post()
                .uri("/api/v1/admin/stadiums/{stadiumId}/seat-registrations", stadiumId)
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new BulkSeatRegistrationRequest(ranges))
                .retrieve()
                .body(BulkSeatRegistrationResponse.class);
        assertThat(response).isNotNull();
        return response;
    }

    private BulkSeatRegistrationResponse registerAfter(
            CountDownLatch start,
            Long stadiumId,
            List<SeatRangeRequest> ranges
    ) throws InterruptedException {
        start.await();
        return register(stadiumId, ranges);
    }

    private HttpClientErrorException postExpectingClientError(Long stadiumId, List<SeatRangeRequest> ranges) {
        return postExpectingClientError(adminToken, stadiumId, ranges);
    }

    private HttpClientErrorException postExpectingClientError(
            String token,
            Long stadiumId,
            List<SeatRangeRequest> ranges
    ) {
        try {
            register(token, stadiumId, ranges);
            throw new AssertionError("Expected client error");
        } catch (HttpClientErrorException ex) {
            return ex;
        }
    }

    private HttpServerErrorException postExpectingServerError(Long stadiumId, List<SeatRangeRequest> ranges) {
        try {
            register(stadiumId, ranges);
            throw new AssertionError("Expected server error");
        } catch (HttpServerErrorException ex) {
            return ex;
        }
    }

    private Game saveGame(Long stadiumId, ZonedDateTime startsAtKst) {
        Long homeTeamId = teamRepository.findByName("LG 트윈스").orElseThrow().getId();
        Long awayTeamId = teamRepository.findByName("두산 베어스").orElseThrow().getId();
        return gameRepository.saveAndFlush(new Game(
                homeTeamId,
                awayTeamId,
                stadiumId,
                startsAtKst.toInstant(),
                startsAtKst.toLocalDate().minusDays(7).atStartOfDay(KST).toInstant()
        ));
    }

    private Instant databaseNow() {
        return jdbcTemplate.queryForObject("SELECT clock_timestamp()", (rs, rowNum) -> rs.getTimestamp(1).toInstant());
    }

    private int seatCount(Long sectionId) {
        return seatRepository.findAllBySectionIdOrderByRowLabelAscSeatNumberAsc(sectionId).size();
    }

    private SeatRangeRequest range(String sectionCode, String rowLabel, int seatFrom, int seatTo) {
        return new SeatRangeRequest(sectionCode, rowLabel, seatFrom, seatTo);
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

    private record StadiumContext(Long id) {
    }
}
