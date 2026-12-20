package com.baseball.ticket.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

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

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Consumer 장애 처리 정책을 실제 Kafka에서 재현한다.
 * 영구 실패는 격리하고, 일시 실패는 복구 후 재시도한다.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.admin.seed.enabled=true",
                "app.admin.seed.email=consumer-fail-admin@example.com",
                "app.admin.seed.password=ConsumerFail123!",
                "app.kafka.consumer-enabled=true",
                "app.kafka.isolation-retry-limit=2",
                "app.outbox.scheduler-enabled=false"
        }
)
@Testcontainers(disabledWithoutDocker = true)
class KafkaConsumerFailureIT {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final String TOPIC = "ticket.reservation-confirmed";
    private static final String GROUP = "ticket-reservation-confirmed";
    private static final String SAME_PARTITION_KEY = "same-partition";

    @Container
    static final PostgreSQLContainer POSTGRES = IntegrationTestContainers.postgres();

    @Container
    static final RedisContainer REDIS = IntegrationTestContainers.redis();

    @Container
    static final KafkaContainer KAFKA = IntegrationTestContainers.kafka();

    @LocalServerPort
    private int port;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private KafkaConsumerProbe consumerProbe;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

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
        registry.add("app.kafka.consumer-enabled", () -> "true");
    }

    @BeforeEach
    void setUp() {
        client = RestClient.builder().baseUrl("http://localhost:" + port).build();
        adminToken = login("consumer-fail-admin@example.com", "ConsumerFail123!");
        consumerProbe.reset();
    }

    @AfterEach
    void tearDown() {
        consumerProbe.reset();
    }

    @Test
    void permanentFailureIsIsolatedAndLaterMessageOnSamePartitionIsProcessed() throws Exception {
        Confirmed eventA = payFixture("실패A");
        Confirmed eventC = payFixture("실패C");
        OutboxEvent outboxA = findOutbox(eventA.reservationId());
        OutboxEvent outboxC = findOutbox(eventC.reservationId());

        SendResult<String, String> sentA = send(SAME_PARTITION_KEY, OutboxEventEnvelope.toJson(outboxA));
        await(() -> notificationCount(outboxA.getId()) == 1);

        UUID poisonId = UUID.randomUUID();
        SendResult<String, String> sentB = send(SAME_PARTITION_KEY, poisonEnvelope(poisonId));
        SendResult<String, String> sentC = send(SAME_PARTITION_KEY, OutboxEventEnvelope.toJson(outboxC));

        assertThat(sentA.getRecordMetadata().partition()).isEqualTo(sentB.getRecordMetadata().partition());
        assertThat(sentB.getRecordMetadata().partition()).isEqualTo(sentC.getRecordMetadata().partition());
        assertThat(sentB.getRecordMetadata().offset()).isLessThan(sentC.getRecordMetadata().offset());

        await(() -> isolatedCount(poisonId) == 1);
        await(() -> notificationCount(outboxC.getId()) == 1);

        assertThat(notificationCount(outboxA.getId())).isEqualTo(1);
        assertThat(consumed(poisonId)).isZero();
        assertThat(consumed(outboxC.getId())).isEqualTo(1);
        assertThat(failedStatus(poisonId)).isEqualTo("ISOLATED");

        long lag = consumerLag(sentB.getRecordMetadata().partition());
        assertThat(lag).isZero();
    }

    @Test
    void transientFailureIsRetriedAfterRecovery() {
        Confirmed confirmed = payFixture("일시실패");
        OutboxEvent event = findOutbox(confirmed.reservationId());
        consumerProbe.failAfterBusiness();

        send(String.valueOf(confirmed.reservationId()), OutboxEventEnvelope.toJson(event));
        sleep(1_500);
        assertThat(notificationCount(event.getId())).isZero();
        assertThat(consumed(event.getId())).isZero();
        assertThat(isolatedCount(event.getId())).isZero();

        consumerProbe.reset();
        await(() -> notificationCount(event.getId()) == 1);
        assertThat(consumed(event.getId())).isEqualTo(1);
    }

    private Confirmed payFixture(String label) {
        Fixture fixture = salesOpenFixture(label);
        String token = userToken(label);
        HoldResponse held = hold(token, fixture.gameId(), fixture.saleSeatIds().get(0));
        CardResponse card = registerCard(token);
        pay(token, held.reservationId(), card.id(), "pay-" + held.reservationId());
        return new Confirmed(held.reservationId());
    }

    private OutboxEvent findOutbox(Long reservationId) {
        return outboxEventRepository.findAll().stream()
                .filter(event -> "RESERVATION_CONFIRMED".equals(event.getEventType())
                        && reservationId.equals(event.getAggregateId()))
                .findFirst()
                .orElseThrow();
    }

    private SendResult<String, String> send(String key, String value) {
        try {
            return kafkaTemplate.send(TOPIC, key, value).get(10, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private String poisonEnvelope(UUID eventId) {
        return "{"
                + "\"eventId\":\"" + eventId + "\","
                + "\"eventType\":\"RESERVATION_CONFIRMED\","
                + "\"eventVersion\":2,"
                + "\"occurredAt\":\"2026-12-20T12:00:00Z\","
                + "\"aggregateType\":\"RESERVATION\","
                + "\"aggregateId\":1,"
                + "\"payload\":{\"reservationId\":1,\"userId\":1}"
                + "}";
    }

    private int notificationCount(UUID eventId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE event_id = ?",
                Integer.class,
                eventId
        );
        return count == null ? 0 : count;
    }

    private int isolatedCount(UUID eventId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM failed_consumer_events WHERE event_id = ? AND status = 'ISOLATED'",
                Integer.class,
                eventId
        );
        return count == null ? 0 : count;
    }

    private String failedStatus(UUID eventId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM failed_consumer_events WHERE event_id = ?",
                String.class,
                eventId
        );
    }

    private int consumed(UUID eventId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM consumed_events WHERE consumer_name = ? AND event_id = ?",
                Integer.class,
                ReservationConfirmedConsumerService.CONSUMER_NAME,
                eventId
        );
        return count == null ? 0 : count;
    }

    private long consumerLag(int partition) throws Exception {
        TopicPartition topicPartition = new TopicPartition(TOPIC, partition);
        try (AdminClient admin = AdminClient.create(Map.of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()
        ))) {
            Map<TopicPartition, OffsetAndMetadata> committed = admin.listConsumerGroupOffsets(GROUP)
                    .partitionsToOffsetAndMetadata()
                    .get(10, TimeUnit.SECONDS);
            long end = admin.listOffsets(Map.of(topicPartition, OffsetSpec.latest()))
                    .partitionResult(topicPartition)
                    .get(10, TimeUnit.SECONDS)
                    .offset();
            OffsetAndMetadata current = committed.get(topicPartition);
            long committedOffset = current == null ? 0L : current.offset();
            return end - committedOffset;
        }
    }

    private void await(BooleanSupplier condition) {
        Instant deadline = Instant.now().plusSeconds(15);
        while (Instant.now().isBefore(deadline)) {
            if (condition.getAsBoolean()) {
                return;
            }
            sleep(200);
        }
        throw new AssertionError("Condition was not met in time");
    }

    private void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    private Fixture salesOpenFixture(String label) {
        Catalog catalog = catalog(label);
        Instant startsAt = databaseNow().atZone(KST).plusDays(3).withHour(18).withMinute(30).withSecond(0).withNano(0)
                .toInstant();
        Game game = saveGameWithSaleSeats(catalog, startsAt);
        return catalog.withGame(game.getId());
    }

    private Catalog catalog(String label) {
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
                game.getId(), catalog.stadiumId(), catalog.saleSectionId(), 12_000
        ));
        for (Long seatId : catalog.saleSeatIds()) {
            gameSeatRepository.save(new GameSeat(game.getId(), catalog.saleSectionId(), seatId));
        }
        gameSeatRepository.flush();
        return game;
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

    private record Catalog(Long stadiumId, Long saleSectionId, Long homeTeamId, Long awayTeamId, List<Long> saleSeatIds) {
        private Fixture withGame(Long gameId) {
            return new Fixture(gameId, saleSeatIds);
        }
    }

    private record Fixture(Long gameId, List<Long> saleSeatIds) {
    }

    private record Confirmed(Long reservationId) {
    }
}
