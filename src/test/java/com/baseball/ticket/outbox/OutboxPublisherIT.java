package com.baseball.ticket.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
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
                "app.admin.seed.email=outbox-admin@example.com",
                "app.admin.seed.password=OutboxAdmin123!",
                "app.outbox.scheduler-enabled=false"
        }
)
@Testcontainers(disabledWithoutDocker = true)
class OutboxPublisherIT {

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
    private OutboxPublisherService outboxPublisherService;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private OutboxPublisherProbe probe;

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
    }

    @BeforeEach
    void setUp() {
        client = RestClient.builder().baseUrl("http://localhost:" + port).build();
        adminToken = login("outbox-admin@example.com", "OutboxAdmin123!");
        probe.reset();
        jdbcTemplate.update("DELETE FROM outbox_events");
    }

    @AfterEach
    void tearDown() {
        probe.reset();
    }

    @Test
    void publishesReservationConfirmedEventToKafkaAndMarksPublished() {
        Confirmed confirmed = confirmedFixture("확정발행");
        OutboxEvent pending = findOutbox("RESERVATION_CONFIRMED", confirmed.reservationId());
        assertThat(pending.getPublishStatus()).isEqualTo(OutboxPublishStatus.PENDING);

        int published = outboxPublisherService.publishDueEvents();

        assertThat(published).isGreaterThanOrEqualTo(1);
        OutboxEvent stored = outboxEventRepository.findById(pending.getId()).orElseThrow();
        assertThat(stored.getPublishStatus()).isEqualTo(OutboxPublishStatus.PUBLISHED);
        assertThat(stored.getPublishedAt()).isNotNull();

        List<ConsumerRecord<String, String>> records = consume("ticket.reservation-confirmed", pending.getId());
        assertThat(records).isNotEmpty();
        ConsumerRecord<String, String> record = records.get(records.size() - 1);
        assertThat(record.key()).isEqualTo(String.valueOf(confirmed.reservationId()));
        assertThat(record.value()).contains("\"eventId\":\"" + pending.getId() + "\"");
        assertThat(record.value()).contains("\"eventType\":\"RESERVATION_CONFIRMED\"");
        assertThat(record.value()).contains("\"eventVersion\":1");
        assertThat(record.value()).contains("\"aggregateId\":" + confirmed.reservationId());
        assertThat(record.value()).contains("\"reservationId\":" + confirmed.reservationId());
        assertThat(record.value()).doesNotContain(VISA_NUMBER);
        assertThat(record.value()).doesNotContain("cardNumber");
    }

    @Test
    void publishesRefundRequestedEventAndLeavesRefundRequested() {
        Confirmed confirmed = confirmedFixture("환불발행");
        cancel(confirmed.token(), confirmed.reservationId(), "cancel-" + confirmed.reservationId());
        outboxPublisherService.publishDueEvents();

        OutboxEvent refundEvent = findOutbox("REFUND_REQUESTED", confirmed.reservationId());
        assertThat(refundEvent.getPublishStatus()).isEqualTo(OutboxPublishStatus.PUBLISHED);
        assertThat(refundRepository.findByReservationId(confirmed.reservationId()).orElseThrow().getStatus())
                .isEqualTo(RefundStatus.REQUESTED);

        List<ConsumerRecord<String, String>> records = consume("ticket.refund-requested", refundEvent.getId());
        assertThat(records).isNotEmpty();
        assertThat(records.get(records.size() - 1).value()).contains("\"eventType\":\"REFUND_REQUESTED\"");
        assertThat(records.get(records.size() - 1).value()).contains("\"refundStatus\":\"REQUESTED\"");
        assertThat(records.get(records.size() - 1).key()).isEqualTo(String.valueOf(confirmed.reservationId()));
    }

    @Test
    void keepsPendingAndUpdatesRetryMetadataWhenSendFails() {
        UUID eventId = insertPending("RESERVATION_CONFIRMED", 9001L);
        probe.failNextSend();

        outboxPublisherService.publishDueEvents();

        OutboxEvent failed = outboxEventRepository.findById(eventId).orElseThrow();
        assertThat(failed.getPublishStatus()).isEqualTo(OutboxPublishStatus.PENDING);
        assertThat(failed.getAttemptCount()).isEqualTo(1);
        assertThat(failed.getNextAttemptAt()).isAfter(failed.getCreatedAt().minusSeconds(1));
        assertThat(failed.getPublishedAt()).isNull();
        jdbcTemplate.update(
                "UPDATE outbox_events SET next_attempt_at = clock_timestamp() + interval '1 hour' WHERE id = ?",
                eventId
        );
        assertThat(consumeAbsent("ticket.reservation-confirmed", eventId)).isEmpty();
    }

    @Test
    void retriesAfterFailureAndPublishesWhenKafkaSendSucceeds() {
        UUID eventId = insertPending("RESERVATION_CONFIRMED", 9002L);
        probe.failNextSend();
        outboxPublisherService.publishDueEvents();
        jdbcTemplate.update("UPDATE outbox_events SET next_attempt_at = clock_timestamp() WHERE id = ?", eventId);

        outboxPublisherService.publishDueEvents();

        OutboxEvent published = outboxEventRepository.findById(eventId).orElseThrow();
        assertThat(published.getPublishStatus()).isEqualTo(OutboxPublishStatus.PUBLISHED);
        assertThat(consume("ticket.reservation-confirmed", eventId)).isNotEmpty();
    }

    @Test
    void republishesWhenKafkaSucceededButPublishedUpdateFailed() {
        UUID eventId = insertPending("REFUND_REQUESTED", 9003L);
        probe.failAfterSend();

        outboxPublisherService.publishDueEvents();

        OutboxEvent stillPending = outboxEventRepository.findById(eventId).orElseThrow();
        assertThat(stillPending.getPublishStatus()).isEqualTo(OutboxPublishStatus.PENDING);
        assertThat(consume("ticket.refund-requested", eventId)).hasSize(1);

        jdbcTemplate.update("UPDATE outbox_events SET next_attempt_at = clock_timestamp() WHERE id = ?", eventId);
        outboxPublisherService.publishDueEvents();

        assertThat(outboxEventRepository.findById(eventId).orElseThrow().getPublishStatus())
                .isEqualTo(OutboxPublishStatus.PUBLISHED);
        assertThat(consume("ticket.refund-requested", eventId)).hasSize(2);
    }

    @Test
    void concurrentPublishersDoNotLoseTheEvent() throws Exception {
        UUID eventId = insertPending("RESERVATION_CONFIRMED", 9004L);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Integer> first = executor.submit(() -> {
                start.await();
                return outboxPublisherService.publishDueEvents();
            });
            Future<Integer> second = executor.submit(() -> {
                start.await();
                return outboxPublisherService.publishDueEvents();
            });
            start.countDown();
            assertThat(first.get() + second.get()).isGreaterThanOrEqualTo(1);
        } finally {
            executor.shutdownNow();
        }

        assertThat(outboxEventRepository.findById(eventId).orElseThrow().getPublishStatus())
                .isEqualTo(OutboxPublishStatus.PUBLISHED);
        assertThat(consume("ticket.reservation-confirmed", eventId)).isNotEmpty();
    }

    @Test
    void failedEventDoesNotBlockAnotherPendingEvent() {
        UUID failing = insertPending("RESERVATION_CONFIRMED", 9005L);
        UUID succeeding = insertPending("REFUND_REQUESTED", 9006L);
        probe.failNextSend();

        outboxPublisherService.publishDueEvents();

        assertThat(outboxEventRepository.findById(failing).orElseThrow().getPublishStatus())
                .isEqualTo(OutboxPublishStatus.PENDING);
        assertThat(outboxEventRepository.findById(succeeding).orElseThrow().getPublishStatus())
                .isEqualTo(OutboxPublishStatus.PUBLISHED);
        assertThat(consume("ticket.refund-requested", succeeding)).isNotEmpty();
    }

    @Test
    void republishesAfterKafkaDisconnectAndRecovery() throws Exception {
        Confirmed confirmed = confirmedFixture("카프카복구");
        OutboxEvent pending = findOutbox("RESERVATION_CONFIRMED", confirmed.reservationId());
        pauseKafka();
        try {
            outboxPublisherService.publishDueEvents();
            OutboxEvent failed = outboxEventRepository.findById(pending.getId()).orElseThrow();
            assertThat(failed.getPublishStatus()).isEqualTo(OutboxPublishStatus.PENDING);
            assertThat(failed.getAttemptCount()).isGreaterThanOrEqualTo(1);
        } finally {
            unpauseKafka();
        }

        jdbcTemplate.update("UPDATE outbox_events SET next_attempt_at = clock_timestamp() WHERE id = ?", pending.getId());
        outboxPublisherService.publishDueEvents();

        OutboxEvent published = outboxEventRepository.findById(pending.getId()).orElseThrow();
        assertThat(published.getPublishStatus()).isEqualTo(OutboxPublishStatus.PUBLISHED);
        List<ConsumerRecord<String, String>> records = consume("ticket.reservation-confirmed", pending.getId());
        assertThat(records).isNotEmpty();
        assertThat(records.get(records.size() - 1).value()).contains("\"eventId\":\"" + pending.getId() + "\"");
    }

    @Test
    void paymentCommitsWhileKafkaIsPaused() throws Exception {
        Fixture fixture = salesOpenFixture("카프카일시정지");
        String token = userToken("kafka-pause");
        HoldResponse held = hold(token, fixture.gameId(), fixture.saleSeatIds().get(0));
        CardResponse card = registerCard(token);
        pauseKafka();
        try {
            pay(token, held.reservationId(), card.id(), "pay-pause-" + held.reservationId());
            OutboxEvent pending = findOutbox("RESERVATION_CONFIRMED", held.reservationId());
            assertThat(pending.getPublishStatus()).isEqualTo(OutboxPublishStatus.PENDING);
        } finally {
            unpauseKafka();
        }

        OutboxEvent pending = findOutbox("RESERVATION_CONFIRMED", held.reservationId());
        jdbcTemplate.update("UPDATE outbox_events SET next_attempt_at = clock_timestamp() WHERE id = ?", pending.getId());
        outboxPublisherService.publishDueEvents();
        assertThat(outboxEventRepository.findById(pending.getId()).orElseThrow().getPublishStatus())
                .isEqualTo(OutboxPublishStatus.PUBLISHED);
        assertThat(consume("ticket.reservation-confirmed", pending.getId())).isNotEmpty();
    }

    @Test
    void rolledBackPublishLeavesEventRetryable() {
        UUID eventId = insertPending("RESERVATION_CONFIRMED", 9007L);
        probe.failAfterSend();
        outboxPublisherService.publishDueEvents();

        assertThat(outboxEventRepository.findById(eventId).orElseThrow().getPublishStatus())
                .isEqualTo(OutboxPublishStatus.PENDING);

        jdbcTemplate.update("UPDATE outbox_events SET next_attempt_at = clock_timestamp() WHERE id = ?", eventId);
        outboxPublisherService.publishDueEvents();
        assertThat(outboxEventRepository.findById(eventId).orElseThrow().getPublishStatus())
                .isEqualTo(OutboxPublishStatus.PUBLISHED);
    }

    private UUID insertPending(String eventType, long aggregateId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO outbox_events (
                    id, event_type, aggregate_type, aggregate_id, payload, publish_status,
                    attempt_count, next_attempt_at, created_at
                ) VALUES (?, ?, 'RESERVATION', ?, ?::jsonb, 'PENDING', 0, clock_timestamp(), clock_timestamp())
                """, id, eventType, aggregateId, "{\"reservationId\":" + aggregateId + "}");
        return id;
    }

    private OutboxEvent findOutbox(String eventType, Long aggregateId) {
        return outboxEventRepository.findAll().stream()
                .filter(event -> eventType.equals(event.getEventType()) && aggregateId.equals(event.getAggregateId()))
                .findFirst()
                .orElseThrow();
    }

    private List<ConsumerRecord<String, String>> consume(String topic, UUID eventId) {
        return consume(topic, eventId, Duration.ofSeconds(10), true);
    }

    private List<ConsumerRecord<String, String>> consumeAbsent(String topic, UUID eventId) {
        return consume(topic, eventId, Duration.ofSeconds(2), false);
    }

    private List<ConsumerRecord<String, String>> consume(
            String topic,
            UUID eventId,
            Duration timeout,
            boolean stopWhenFound
    ) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "outbox-it-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        List<ConsumerRecord<String, String>> matched = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(topic));
            Instant deadline = Instant.now().plus(timeout);
            while (Instant.now().isBefore(deadline)) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(400));
                for (ConsumerRecord<String, String> record : records) {
                    if (record.value() != null && record.value().contains(eventId.toString())) {
                        matched.add(record);
                    }
                }
                if (stopWhenFound && !matched.isEmpty()) {
                    break;
                }
            }
        }
        return matched;
    }

    private void pauseKafka() {
        KAFKA.getDockerClient().pauseContainerCmd(KAFKA.getContainerId()).exec();
    }

    private void unpauseKafka() throws InterruptedException {
        KAFKA.getDockerClient().unpauseContainerCmd(KAFKA.getContainerId()).exec();
        Instant deadline = Instant.now().plusSeconds(20);
        while (Instant.now().isBefore(deadline)) {
            try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(consumerProps())) {
                consumer.listTopics(Duration.ofSeconds(2));
                return;
            } catch (RuntimeException ignored) {
                Thread.sleep(300);
            }
        }
        throw new IllegalStateException("Kafka did not recover after unpause");
    }

    private Properties consumerProps() {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "outbox-it-ready-" + UUID.randomUUID());
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        return props;
    }

    private Confirmed confirmedFixture(String label) {
        Fixture fixture = salesOpenFixture(label);
        String token = userToken(label);
        HoldResponse held = hold(token, fixture.gameId(), fixture.saleSeatIds().get(0));
        CardResponse card = registerCard(token);
        pay(token, held.reservationId(), card.id(), "pay-" + held.reservationId());
        return new Confirmed(token, held.reservationId());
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
        Long stadiumId = createStadium("아웃박스장-" + suffix);
        Long saleSectionId = createSection(stadiumId, "S01", "판매 구역");
        registerSeats(stadiumId, "S01", "A", 1, 2);
        Long homeTeamId = createTeam("아웃박스홈-" + suffix);
        Long awayTeamId = createTeam("아웃박스원정-" + suffix);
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
                .body(new RegisterCardRequest("아웃박스카드", VISA_NUMBER, todayKst().plusYears(2), CardBrand.VISA))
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
