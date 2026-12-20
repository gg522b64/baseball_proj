package com.baseball.ticket.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.baseball.ticket.auth.dto.LoginRequest;
import com.baseball.ticket.auth.dto.SignupRequest;
import com.baseball.ticket.auth.dto.TokenResponse;
import com.baseball.ticket.game.Game;
import com.baseball.ticket.game.GameRepository;
import com.baseball.ticket.game.GameSeat;
import com.baseball.ticket.game.GameSeatRepository;
import com.baseball.ticket.game.GameSectionPrice;
import com.baseball.ticket.game.GameSectionPriceRepository;
import com.baseball.ticket.payment.CardBrand;
import com.baseball.ticket.payment.dto.CardResponse;
import com.baseball.ticket.payment.dto.PaymentRequest;
import com.baseball.ticket.payment.dto.RegisterCardRequest;
import com.baseball.ticket.refund.RefundRepository;
import com.baseball.ticket.refund.RefundStatus;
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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.admin.seed.enabled=true",
                "app.admin.seed.email=outbox-down-admin@example.com",
                "app.admin.seed.password=OutboxDown123!",
                "app.outbox.scheduler-enabled=false",
                "app.outbox.publish-timeout=2s"
        }
)
@Testcontainers(disabledWithoutDocker = true)
class OutboxKafkaUnavailableIT {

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
    private OutboxPublisherService outboxPublisherService;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private RefundRepository refundRepository;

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
        registry.add("spring.kafka.bootstrap-servers", () -> "127.0.0.1:1");
    }

    @BeforeEach
    void setUp() {
        client = RestClient.builder().baseUrl("http://localhost:" + port).build();
        adminToken = login("outbox-down-admin@example.com", "OutboxDown123!");
    }

    @Test
    void paymentAndCancelCommitWhenKafkaIsUnavailableAndRefundStaysRequested() {
        Fixture fixture = salesOpenFixture("카프카장애");
        String token = userToken("kafka-down");
        HoldResponse held = hold(token, fixture.gameId(), fixture.saleSeatIds().get(0));
        CardResponse card = registerCard(token);

        pay(token, held.reservationId(), card.id(), "pay-down-" + held.reservationId());
        assertThat(reservationRepository.findById(held.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CONFIRMED);
        OutboxEvent confirmedEvent = findOutbox("RESERVATION_CONFIRMED", held.reservationId());
        assertThat(confirmedEvent.getPublishStatus()).isEqualTo(OutboxPublishStatus.PENDING);

        cancel(token, held.reservationId(), "cancel-down-" + held.reservationId());
        assertThat(reservationRepository.findById(held.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CANCELLED);
        assertThat(refundRepository.findByReservationId(held.reservationId()).orElseThrow().getStatus())
                .isEqualTo(RefundStatus.REQUESTED);

        outboxPublisherService.publishDueEvents();

        assertThat(outboxEventRepository.findById(confirmedEvent.getId()).orElseThrow().getPublishStatus())
                .isEqualTo(OutboxPublishStatus.PENDING);
        OutboxEvent refundEvent = findOutbox("REFUND_REQUESTED", held.reservationId());
        assertThat(refundEvent.getPublishStatus()).isEqualTo(OutboxPublishStatus.PENDING);
        assertThat(refundEvent.getAttemptCount()).isGreaterThanOrEqualTo(1);
        assertThat(refundRepository.findByReservationId(held.reservationId()).orElseThrow().getStatus())
                .isEqualTo(RefundStatus.REQUESTED);
    }

    private OutboxEvent findOutbox(String eventType, Long aggregateId) {
        return outboxEventRepository.findAll().stream()
                .filter(event -> eventType.equals(event.getEventType()) && aggregateId.equals(event.getAggregateId()))
                .findFirst()
                .orElseThrow();
    }

    private Fixture salesOpenFixture(String label) {
        String suffix = label + "-" + UUID.randomUUID().toString().substring(0, 8);
        Long stadiumId = createStadium("장애장-" + suffix);
        Long saleSectionId = createSection(stadiumId, "S01", "판매 구역");
        registerSeats(stadiumId, "S01", "A", 1, 2);
        Long homeTeamId = createTeam("장애홈-" + suffix);
        Long awayTeamId = createTeam("장애원정-" + suffix);
        assignHome(homeTeamId, stadiumId);
        List<Long> saleSeatIds = seatRepository.findAllBySectionIdOrderByRowLabelAscSeatNumberAsc(saleSectionId)
                .stream()
                .map(Seat::getId)
                .toList();
        Instant startsAt = databaseNow().atZone(KST).plusDays(3).withHour(18).withMinute(30).withSecond(0).withNano(0)
                .toInstant();
        Game game = gameRepository.saveAndFlush(new Game(
                homeTeamId, awayTeamId, stadiumId, startsAt,
                startsAt.atZone(KST).toLocalDate().minusDays(7).atStartOfDay(KST).toInstant()
        ));
        gameSectionPriceRepository.saveAndFlush(new GameSectionPrice(game.getId(), stadiumId, saleSectionId, 12_000));
        for (Long seatId : saleSeatIds) {
            gameSeatRepository.save(new GameSeat(game.getId(), saleSectionId, seatId));
        }
        gameSeatRepository.flush();
        return new Fixture(game.getId(), saleSeatIds);
    }

    private HoldResponse hold(String token, Long gameId, Long seatId) {
        return client.post()
                .uri("/api/v1/games/{gameId}/seats/{seatId}/holds", gameId, seatId)
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .retrieve()
                .body(HoldResponse.class);
    }

    private CardResponse registerCard(String token) {
        return client.post()
                .uri("/api/v1/cards")
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterCardRequest("장애카드", "4111111111111111", todayKst().plusYears(2), CardBrand.VISA))
                .retrieve()
                .body(CardResponse.class);
    }

    private void pay(String token, Long reservationId, Long cardId, String idempotencyKey) {
        client.post()
                .uri("/api/v1/reservations/{reservationId}/payments", reservationId)
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new PaymentRequest(cardId))
                .retrieve()
                .toBodilessEntity();
    }

    private void cancel(String token, Long reservationId, String idempotencyKey) {
        client.post()
                .uri("/api/v1/reservations/{reservationId}/cancellations", reservationId)
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .header("Idempotency-Key", idempotencyKey)
                .retrieve()
                .toBodilessEntity();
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

    private String bearer(String token) {
        return "Bearer " + token;
    }

    private record Fixture(Long gameId, List<Long> saleSeatIds) {
    }
}
