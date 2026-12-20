package com.baseball.ticket.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import com.baseball.ticket.outbox.dto.FailedConsumerEventDetailResponse;
import com.baseball.ticket.outbox.dto.FailedConsumerEventPayloadRequest;
import com.baseball.ticket.outbox.dto.FailedConsumerEventSummaryResponse;
import com.baseball.ticket.payment.CardBrand;
import com.baseball.ticket.payment.Payment;
import com.baseball.ticket.payment.PaymentRepository;
import com.baseball.ticket.payment.dto.CardResponse;
import com.baseball.ticket.payment.dto.PaymentRequest;
import com.baseball.ticket.payment.dto.RegisterCardRequest;
import com.baseball.ticket.refund.Refund;
import com.baseball.ticket.refund.RefundRepository;
import com.baseball.ticket.refund.RefundStatus;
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
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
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
                "app.admin.seed.email=consumer-iso-admin@example.com",
                "app.admin.seed.password=ConsumerIso123!",
                "app.kafka.consumer-enabled=true",
                "app.kafka.isolation-retry-limit=2",
                "app.outbox.scheduler-enabled=false"
        }
)
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class KafkaConsumerIsolationIT {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final String CONFIRMED_TOPIC = "ticket.reservation-confirmed";
    private static final String REFUND_TOPIC = "ticket.refund-requested";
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
    private PaymentRepository paymentRepository;

    @Autowired
    private RefundRepository refundRepository;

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
        adminToken = login("consumer-iso-admin@example.com", "ConsumerIso123!");
        consumerProbe.reset();
    }

    @AfterEach
    void tearDown() {
        consumerProbe.reset();
    }

    @Test
    @Order(1)
    void isolationCommitFailureKeepsRedeliveryAndDoesNotAck() {
        Confirmed eventC = payFixture("격리커밋실패C");
        OutboxEvent outboxC = findOutbox("RESERVATION_CONFIRMED", eventC.reservationId());
        consumerProbe.failBeforeIsolationCommit();

        UUID poisonId = UUID.randomUUID();
        send(CONFIRMED_TOPIC, SAME_PARTITION_KEY, poisonEnvelope(poisonId, "RESERVATION_CONFIRMED"));
        send(CONFIRMED_TOPIC, SAME_PARTITION_KEY, OutboxEventEnvelope.toJson(outboxC));

        sleep(3_500);
        assertThat(failedStatusByEvent(poisonId)).isEqualTo("RETRYING");
        assertThat(notificationCount(outboxC.getId())).isZero();
        assertThat(consumed(ReservationConfirmedConsumerService.CONSUMER_NAME, poisonId)).isZero();

        consumerProbe.reset();
        await(() -> isolatedCount(poisonId) == 1);
        await(() -> notificationCount(outboxC.getId()) == 1);
        assertThat(consumed(ReservationConfirmedConsumerService.CONSUMER_NAME, poisonId)).isZero();
    }

    @Test
    @Order(2)
    void redeliveryAfterIsolationCommitDoesNotDuplicateFailureRecord() {
        Confirmed eventC = payFixture("격리재전달C");
        OutboxEvent outboxC = findOutbox("RESERVATION_CONFIRMED", eventC.reservationId());
        consumerProbe.failAfterIsolationCommit();

        UUID poisonId = UUID.randomUUID();
        send(CONFIRMED_TOPIC, SAME_PARTITION_KEY, poisonEnvelope(poisonId, "RESERVATION_CONFIRMED"));
        send(CONFIRMED_TOPIC, SAME_PARTITION_KEY, OutboxEventEnvelope.toJson(outboxC));

        await(() -> isolatedCount(poisonId) == 1);
        await(() -> notificationCount(outboxC.getId()) == 1);
        assertThat(failedRowCount(poisonId)).isEqualTo(1);
        assertThat(consumed(ReservationConfirmedConsumerService.CONSUMER_NAME, poisonId)).isZero();
    }

    @Test
    @Order(3)
    void reprocessIsolatedReservationEventCreatesOneNotification() {
        Confirmed confirmed = payFixture("재처리알림");
        OutboxEvent event = findOutbox("RESERVATION_CONFIRMED", confirmed.reservationId());
        UUID poisonId = UUID.randomUUID();
        send(CONFIRMED_TOPIC, String.valueOf(confirmed.reservationId()), poisonEnvelope(poisonId, "RESERVATION_CONFIRMED"));
        await(() -> isolatedCount(poisonId) == 1);

        long failedId = failedId(poisonId);
        replacePayload(failedId, OutboxEventEnvelope.toJson(event));
        FailedConsumerEventSummaryResponse first = reprocess(failedId);
        assertThat(first.reprocessStatus()).isEqualTo(FailedConsumerReprocessStatus.SUCCEEDED);
        await(() -> notificationCount(event.getId()) == 1);
        assertThat(consumed(ReservationConfirmedConsumerService.CONSUMER_NAME, event.getId())).isEqualTo(1);
        assertThat(failedRowCount(poisonId)).isEqualTo(1);

        FailedConsumerEventSummaryResponse second = reprocess(failedId);
        assertThat(second.reprocessStatus()).isEqualTo(FailedConsumerReprocessStatus.SUCCEEDED);
        assertThat(notificationCount(event.getId())).isEqualTo(1);
        assertThat(consumed(ReservationConfirmedConsumerService.CONSUMER_NAME, event.getId())).isEqualTo(1);
    }

    @Test
    @Order(4)
    void refundTopicIsolatesPermanentFailureAndReprocessDoesNotCompleteTwice() {
        Confirmed eventA = payFixture("환불격리A");
        Confirmed eventC = payFixture("환불격리C");
        cancel(eventA.token(), eventA.reservationId(), "cancel-iso-a-" + eventA.reservationId());
        cancel(eventC.token(), eventC.reservationId(), "cancel-iso-c-" + eventC.reservationId());
        OutboxEvent outboxA = findOutbox("REFUND_REQUESTED", eventA.reservationId());
        OutboxEvent outboxC = findOutbox("REFUND_REQUESTED", eventC.reservationId());

        send(REFUND_TOPIC, SAME_PARTITION_KEY, OutboxEventEnvelope.toJson(outboxA));
        await(() -> refundStatus(eventA.reservationId()) == RefundStatus.COMPLETED);

        UUID poisonId = UUID.randomUUID();
        send(REFUND_TOPIC, SAME_PARTITION_KEY, poisonEnvelope(poisonId, "REFUND_REQUESTED"));
        send(REFUND_TOPIC, SAME_PARTITION_KEY, OutboxEventEnvelope.toJson(outboxC));

        await(() -> isolatedCount(poisonId) == 1);
        await(() -> refundStatus(eventC.reservationId()) == RefundStatus.COMPLETED);
        assertThat(consumed(RefundRequestedConsumerService.CONSUMER_NAME, poisonId)).isZero();
        Instant completedAt = refundRepository.findByReservationId(eventC.reservationId()).orElseThrow().getCompletedAt();

        long failedId = failedId(poisonId);
        replacePayload(failedId, OutboxEventEnvelope.toJson(outboxC));
        FailedConsumerEventSummaryResponse result = reprocess(failedId);
        assertThat(result.reprocessStatus()).isEqualTo(FailedConsumerReprocessStatus.SUCCEEDED);
        Refund refund = refundRepository.findByReservationId(eventC.reservationId()).orElseThrow();
        assertThat(refund.getStatus()).isEqualTo(RefundStatus.COMPLETED);
        assertThat(refund.getCompletedAt()).isEqualTo(completedAt);
        assertThat(consumed(RefundRequestedConsumerService.CONSUMER_NAME, outboxC.getId())).isEqualTo(1);
    }

    @Test
    @Order(5)
    void reprocessTechnicalFailureRollsBackAndKeepsFailureRecord() {
        Confirmed confirmed = payFixture("재처리롤백");
        OutboxEvent event = findOutbox("RESERVATION_CONFIRMED", confirmed.reservationId());
        UUID poisonId = UUID.randomUUID();
        send(CONFIRMED_TOPIC, String.valueOf(confirmed.reservationId()), poisonEnvelope(poisonId, "RESERVATION_CONFIRMED"));
        await(() -> isolatedCount(poisonId) == 1);

        long failedId = failedId(poisonId);
        String originalPayload = detail(failedId).payload();
        replacePayload(failedId, OutboxEventEnvelope.toJson(event));
        consumerProbe.failAfterBusiness();

        assertThatThrownBy(() -> reprocess(failedId))
                .isInstanceOf(HttpClientErrorException.BadRequest.class);
        assertThat(notificationCount(event.getId())).isZero();
        assertThat(consumed(ReservationConfirmedConsumerService.CONSUMER_NAME, event.getId())).isZero();
        assertThat(reprocessStatus(failedId)).isEqualTo("FAILED");
        assertThat(detail(failedId).payload()).isEqualTo(OutboxEventEnvelope.toJson(event));
        assertThat(originalPayload).contains("\"eventVersion\":2");
        assertThat(failedRowCount(poisonId)).isEqualTo(1);

        consumerProbe.reset();
        FailedConsumerEventSummaryResponse recovered = reprocess(failedId);
        assertThat(recovered.reprocessStatus()).isEqualTo(FailedConsumerReprocessStatus.SUCCEEDED);
        assertThat(notificationCount(event.getId())).isEqualTo(1);
    }

    @Test
    @Order(6)
    void sameAggregateLaterStateDoesNotBreakReprocess() {
        Confirmed confirmed = payFixture("동일집합");
        OutboxEvent confirmedEvent = findOutbox("RESERVATION_CONFIRMED", confirmed.reservationId());
        String key = String.valueOf(confirmed.reservationId());

        UUID poisonId = UUID.randomUUID();
        send(CONFIRMED_TOPIC, key, poisonEnvelope(poisonId, "RESERVATION_CONFIRMED"));
        send(CONFIRMED_TOPIC, key, OutboxEventEnvelope.toJson(confirmedEvent));
        await(() -> isolatedCount(poisonId) == 1);
        await(() -> notificationCount(confirmedEvent.getId()) == 1);

        cancel(confirmed.token(), confirmed.reservationId(), "cancel-agg-" + confirmed.reservationId());
        OutboxEvent refundEvent = findOutbox("REFUND_REQUESTED", confirmed.reservationId());
        send(REFUND_TOPIC, key, OutboxEventEnvelope.toJson(refundEvent));
        await(() -> refundStatus(confirmed.reservationId()) == RefundStatus.COMPLETED);

        long failedId = failedId(poisonId);
        replacePayload(failedId, OutboxEventEnvelope.toJson(confirmedEvent));
        FailedConsumerEventSummaryResponse result = reprocess(failedId);
        assertThat(result.reprocessStatus()).isEqualTo(FailedConsumerReprocessStatus.SUCCEEDED);
        assertThat(notificationCount(confirmedEvent.getId())).isEqualTo(1);
        assertThat(refundStatus(confirmed.reservationId())).isEqualTo(RefundStatus.COMPLETED);
        assertThat(consumed(ReservationConfirmedConsumerService.CONSUMER_NAME, confirmedEvent.getId())).isEqualTo(1);
    }

    @Test
    @Order(7)
    void userCannotAccessReprocessAndAdminMetricsAreVisible() {
        Confirmed confirmed = payFixture("권한");
        UUID poisonId = UUID.randomUUID();
        send(CONFIRMED_TOPIC, String.valueOf(confirmed.reservationId()), poisonEnvelope(poisonId, "RESERVATION_CONFIRMED"));
        await(() -> isolatedCount(poisonId) == 1);
        long failedId = failedId(poisonId);

        assertThatThrownBy(() -> client.post()
                .uri("/api/v1/admin/failed-events/{id}/reprocess", failedId)
                .header(HttpHeaders.AUTHORIZATION, bearer(confirmed.token()))
                .retrieve()
                .toBodilessEntity())
                .isInstanceOf(HttpClientErrorException.Forbidden.class);

        FailedConsumerEventMetrics metrics = client.get()
                .uri("/api/v1/admin/failed-events/metrics")
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .retrieve()
                .body(FailedConsumerEventMetrics.class);
        assertThat(metrics.isolatedCount()).isGreaterThanOrEqualTo(1);

        String info = client.get()
                .uri("/actuator/info")
                .retrieve()
                .body(String.class);
        assertThat(info).contains("failedConsumerEvents");
        assertThat(info).contains("isolatedCount");
    }

    @Test
    @Order(8)
    void dataMismatchIsNotIsolatedAutomatically() {
        Confirmed confirmed = payFixture("정합성재시도");
        UUID eventId = UUID.randomUUID();
        String mismatch = "{"
                + "\"eventId\":\"" + eventId + "\","
                + "\"eventType\":\"RESERVATION_CONFIRMED\","
                + "\"eventVersion\":1,"
                + "\"occurredAt\":\"2026-12-20T12:00:00Z\","
                + "\"aggregateType\":\"RESERVATION\","
                + "\"aggregateId\":999999,"
                + "\"payload\":{\"reservationId\":999999,\"userId\":1}"
                + "}";
        send(CONFIRMED_TOPIC, String.valueOf(confirmed.reservationId()), mismatch);

        sleep(3_500);
        assertThat(failedRowCount(eventId)).isZero();
        assertThat(consumed(ReservationConfirmedConsumerService.CONSUMER_NAME, eventId)).isZero();
        assertThat(notificationCount(eventId)).isZero();
    }

    private Confirmed payFixture(String label) {
        Fixture fixture = salesOpenFixture(label);
        String token = userToken(label);
        HoldResponse held = hold(token, fixture.gameId(), fixture.saleSeatIds().get(0));
        CardResponse card = registerCard(token);
        pay(token, held.reservationId(), card.id(), "pay-" + held.reservationId());
        return new Confirmed(token, held.reservationId());
    }

    private OutboxEvent findOutbox(String eventType, Long reservationId) {
        return outboxEventRepository.findAll().stream()
                .filter(event -> eventType.equals(event.getEventType())
                        && reservationId.equals(event.getAggregateId()))
                .findFirst()
                .orElseThrow();
    }

    private SendResult<String, String> send(String topic, String key, String value) {
        try {
            return kafkaTemplate.send(topic, key, value).get(10, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private String poisonEnvelope(UUID eventId, String eventType) {
        return "{"
                + "\"eventId\":\"" + eventId + "\","
                + "\"eventType\":\"" + eventType + "\","
                + "\"eventVersion\":2,"
                + "\"occurredAt\":\"2026-12-20T12:00:00Z\","
                + "\"aggregateType\":\"RESERVATION\","
                + "\"aggregateId\":1,"
                + "\"payload\":{\"reservationId\":1,\"userId\":1}"
                + "}";
    }

    private void replacePayload(long id, String payload) {
        client.put()
                .uri("/api/v1/admin/failed-events/{id}/payload", id)
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new FailedConsumerEventPayloadRequest(payload))
                .retrieve()
                .toBodilessEntity();
    }

    private FailedConsumerEventSummaryResponse reprocess(long id) {
        return client.post()
                .uri("/api/v1/admin/failed-events/{id}/reprocess", id)
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .retrieve()
                .body(FailedConsumerEventSummaryResponse.class);
    }

    private FailedConsumerEventDetailResponse detail(long id) {
        return client.get()
                .uri("/api/v1/admin/failed-events/{id}", id)
                .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                .retrieve()
                .body(FailedConsumerEventDetailResponse.class);
    }

    private int notificationCount(UUID eventId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE event_id = ?",
                Integer.class,
                eventId
        );
        return count == null ? 0 : count;
    }

    private int consumed(String consumerName, UUID eventId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM consumed_events WHERE consumer_name = ? AND event_id = ?",
                Integer.class,
                consumerName,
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

    private int failedRowCount(UUID eventId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM failed_consumer_events WHERE event_id = ?",
                Integer.class,
                eventId
        );
        return count == null ? 0 : count;
    }

    private String failedStatusByEvent(UUID eventId) {
        List<String> statuses = jdbcTemplate.query(
                "SELECT status FROM failed_consumer_events WHERE event_id = ?",
                (rs, rowNum) -> rs.getString(1),
                eventId
        );
        return statuses.isEmpty() ? null : statuses.get(0);
    }

    private long failedId(UUID eventId) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM failed_consumer_events WHERE event_id = ?",
                Long.class,
                eventId
        );
    }

    private String reprocessStatus(long id) {
        return jdbcTemplate.queryForObject(
                "SELECT reprocess_status FROM failed_consumer_events WHERE id = ?",
                String.class,
                id
        );
    }

    private RefundStatus refundStatus(Long reservationId) {
        return refundRepository.findByReservationId(reservationId).orElseThrow().getStatus();
    }

    private void await(BooleanSupplier condition) {
        Instant deadline = Instant.now().plusSeconds(20);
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
        Long stadiumId = createStadium("격리장-" + suffix);
        Long saleSectionId = createSection(stadiumId, "S01", "판매 구역");
        registerSeats(stadiumId, "S01", "A", 1, 2);
        Long homeTeamId = createTeam("격리홈-" + suffix);
        Long awayTeamId = createTeam("격리원정-" + suffix);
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
                .body(new RegisterCardRequest("격리카드", "4111111111111111", todayKst().plusYears(2), CardBrand.VISA))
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

    private record Catalog(Long stadiumId, Long saleSectionId, Long homeTeamId, Long awayTeamId, List<Long> saleSeatIds) {
        private Fixture withGame(Long gameId) {
            return new Fixture(gameId, saleSeatIds);
        }
    }

    private record Fixture(Long gameId, List<Long> saleSeatIds) {
    }

    private record Confirmed(String token, Long reservationId) {
    }
}
