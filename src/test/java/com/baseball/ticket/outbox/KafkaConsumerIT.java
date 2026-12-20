package com.baseball.ticket.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;

import com.baseball.ticket.auth.dto.LoginRequest;
import com.baseball.ticket.auth.dto.SignupRequest;
import com.baseball.ticket.auth.dto.TokenResponse;
import com.baseball.ticket.common.exception.ErrorResponse;
import com.baseball.ticket.game.Game;
import com.baseball.ticket.game.GameRepository;
import com.baseball.ticket.game.GameSeat;
import com.baseball.ticket.game.GameSeatRepository;
import com.baseball.ticket.game.GameSectionPrice;
import com.baseball.ticket.game.GameSectionPriceRepository;
import com.baseball.ticket.notification.NotificationRepository;
import com.baseball.ticket.notification.dto.NotificationPageResponse;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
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
                "app.admin.seed.email=consumer-admin@example.com",
                "app.admin.seed.password=ConsumerAdmin123!",
                "app.kafka.consumer-enabled=true",
                "app.outbox.scheduler-enabled=false"
        }
)
@Testcontainers(disabledWithoutDocker = true)
class KafkaConsumerIT {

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
    private ReservationConfirmedConsumerService reservationConfirmedConsumerService;

    @Autowired
    private RefundRequestedConsumerService refundRequestedConsumerService;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private RefundRepository refundRepository;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private KafkaConsumerProbe consumerProbe;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private KafkaListenerEndpointRegistry listenerRegistry;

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
        adminToken = login("consumer-admin@example.com", "ConsumerAdmin123!");
        consumerProbe.reset();
    }

    @AfterEach
    void tearDown() {
        consumerProbe.reset();
        startListeners();
        if (!KAFKA.isRunning()) {
            KAFKA.start();
        }
        try {
            KAFKA.getDockerClient().unpauseContainerCmd(KAFKA.getContainerId()).exec();
        } catch (RuntimeException ignored) {
            // already running
        }
    }

    @Test
    void consumesReservationConfirmedAndCreatesNotification() {
        Confirmed confirmed = payFixture("확정알림");
        OutboxEvent event = publish("RESERVATION_CONFIRMED", confirmed.reservationId());

        await(() -> notificationRepository.findAll().stream().anyMatch(n -> event.getId().equals(n.getEventId())));

        var notification = notificationRepository.findAll().stream()
                .filter(n -> event.getId().equals(n.getEventId()))
                .findFirst()
                .orElseThrow();
        assertThat(notification.getMessage()).contains("예약번호 " + confirmed.reservationId());
        assertThat(notification.getMessage()).doesNotContain(VISA_NUMBER);
        assertThat(consumed(ReservationConfirmedConsumerService.CONSUMER_NAME, event.getId())).isEqualTo(1);
    }

    @Test
    void consumesRefundRequestedAndCompletesRefund() {
        Confirmed confirmed = payFixture("환불완료");
        cancel(confirmed.token(), confirmed.reservationId(), "cancel-" + confirmed.reservationId());
        OutboxEvent event = publish("REFUND_REQUESTED", confirmed.reservationId());

        await(() -> refundRepository.findByReservationId(confirmed.reservationId()).orElseThrow().getStatus()
                == RefundStatus.COMPLETED);

        Refund refund = refundRepository.findByReservationId(confirmed.reservationId()).orElseThrow();
        assertThat(refund.getStatus()).isEqualTo(RefundStatus.COMPLETED);
        assertThat(refund.getCompletedAt()).isNotNull();
        assertThat(refund.getCompletedAt()).isAfterOrEqualTo(refund.getRequestedAt());
        assertThat(consumed(RefundRequestedConsumerService.CONSUMER_NAME, event.getId())).isEqualTo(1);
    }

    @Test
    void duplicateReservationConfirmedCreatesOneNotification() {
        Confirmed confirmed = payFixture("확정중복");
        OutboxEvent event = publish("RESERVATION_CONFIRMED", confirmed.reservationId());
        await(() -> notificationCount(event.getId()) == 1);

        send(event);
        reservationConfirmedConsumerService.consume(envelopeOf(event));

        await(() -> consumed(ReservationConfirmedConsumerService.CONSUMER_NAME, event.getId()) == 1);
        assertThat(notificationCount(event.getId())).isEqualTo(1);
    }

    @Test
    void duplicateRefundRequestedCompletesOnce() {
        Confirmed confirmed = payFixture("환불중복");
        cancel(confirmed.token(), confirmed.reservationId(), "cancel-dup-" + confirmed.reservationId());
        OutboxEvent event = publish("REFUND_REQUESTED", confirmed.reservationId());
        await(() -> refundRepository.findByReservationId(confirmed.reservationId()).orElseThrow().getStatus()
                == RefundStatus.COMPLETED);
        Instant completedAt = refundRepository.findByReservationId(confirmed.reservationId()).orElseThrow().getCompletedAt();

        send(event);
        refundRequestedConsumerService.consume(envelopeOf(event));

        Refund refund = refundRepository.findByReservationId(confirmed.reservationId()).orElseThrow();
        assertThat(refund.getStatus()).isEqualTo(RefundStatus.COMPLETED);
        assertThat(refund.getCompletedAt()).isEqualTo(completedAt);
        assertThat(consumed(RefundRequestedConsumerService.CONSUMER_NAME, event.getId())).isEqualTo(1);
    }

    @Test
    void rollsBackConsumedEventWhenBusinessWriteFails() {
        Confirmed confirmed = payFixture("이력롤백");
        consumerProbe.failAfterBusiness();
        OutboxEvent event = publish("RESERVATION_CONFIRMED", confirmed.reservationId());

        sleep(1500);
        assertThat(notificationCount(event.getId())).isZero();
        assertThat(consumed(ReservationConfirmedConsumerService.CONSUMER_NAME, event.getId())).isZero();

        consumerProbe.reset();
        await(() -> notificationCount(event.getId()) == 1);
        assertThat(consumed(ReservationConfirmedConsumerService.CONSUMER_NAME, event.getId())).isEqualTo(1);
    }

    @Test
    void redeliveryAfterSuccessfulCommitDoesNotRepeatBusiness() {
        Confirmed confirmed = payFixture("오프셋재전달");
        OutboxEvent event = publish("RESERVATION_CONFIRMED", confirmed.reservationId());
        await(() -> notificationCount(event.getId()) == 1);

        reservationConfirmedConsumerService.consume(envelopeOf(event));
        send(event);

        sleep(1000);
        assertThat(notificationCount(event.getId())).isEqualTo(1);
        assertThat(consumed(ReservationConfirmedConsumerService.CONSUMER_NAME, event.getId())).isEqualTo(1);
    }

    @Test
    void restartAndDuplicateDeliveryKeepsSingleNotification() {
        Confirmed confirmed = payFixture("재시작중복");
        OutboxEvent event = publish("RESERVATION_CONFIRMED", confirmed.reservationId());
        await(() -> notificationCount(event.getId()) == 1);

        stopListeners();
        send(event);
        startListeners();

        sleep(1500);
        assertThat(notificationCount(event.getId())).isEqualTo(1);
        assertThat(consumed(ReservationConfirmedConsumerService.CONSUMER_NAME, event.getId())).isEqualTo(1);
    }

    @Test
    void concurrentConsumersCreateOneNotification() throws Exception {
        Confirmed confirmed = payFixture("동시소비");
        OutboxEvent event = findOutbox("RESERVATION_CONFIRMED", confirmed.reservationId());
        String envelope = envelopeOf(event);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<?> first = executor.submit(() -> {
                awaitLatch(start);
                reservationConfirmedConsumerService.consume(envelope);
            });
            Future<?> second = executor.submit(() -> {
                awaitLatch(start);
                reservationConfirmedConsumerService.consume(envelope);
            });
            start.countDown();
            first.get();
            second.get();
        } finally {
            executor.shutdownNow();
        }

        assertThat(notificationCount(event.getId())).isEqualTo(1);
        assertThat(consumed(ReservationConfirmedConsumerService.CONSUMER_NAME, event.getId())).isEqualTo(1);
    }

    @Test
    void rejectsMissingRefundAndMismatchedPayload() {
        Confirmed confirmed = payFixture("환불불일치");
        cancel(confirmed.token(), confirmed.reservationId(), "cancel-bad-" + confirmed.reservationId());
        Payment payment = paymentRepository.findByReservationId(confirmed.reservationId()).orElseThrow();
        Refund refund = refundRepository.findByReservationId(confirmed.reservationId()).orElseThrow();

        UUID missingEventId = UUID.randomUUID();
        UUID mismatchEventId = UUID.randomUUID();
        UUID versionEventId = UUID.randomUUID();
        String missingRefund = envelope(
                missingEventId,
                "REFUND_REQUESTED",
                1,
                confirmed.reservationId(),
                "{\"reservationId\":%d,\"userId\":1,\"gameId\":1,\"gameSeatId\":1,\"paymentId\":%d,\"refundId\":999999,\"amount\":%d,\"refundStatus\":\"REQUESTED\"}"
                        .formatted(confirmed.reservationId(), payment.getId(), payment.getAmount())
        );
        assertThatThrownBy(() -> refundRequestedConsumerService.consume(missingRefund))
                .isInstanceOf(KafkaEventProcessingException.class);

        String mismatchedAmount = envelope(
                mismatchEventId,
                "REFUND_REQUESTED",
                1,
                confirmed.reservationId(),
                "{\"reservationId\":%d,\"userId\":1,\"gameId\":1,\"gameSeatId\":1,\"paymentId\":%d,\"refundId\":%d,\"amount\":1,\"refundStatus\":\"REQUESTED\"}"
                        .formatted(confirmed.reservationId(), payment.getId(), refund.getId())
        );
        assertThatThrownBy(() -> refundRequestedConsumerService.consume(mismatchedAmount))
                .isInstanceOf(KafkaEventProcessingException.class);

        String unsupportedVersion = envelope(
                versionEventId,
                "REFUND_REQUESTED",
                2,
                confirmed.reservationId(),
                "{\"reservationId\":%d,\"paymentId\":%d,\"refundId\":%d,\"amount\":%d}"
                        .formatted(confirmed.reservationId(), payment.getId(), refund.getId(), payment.getAmount())
        );
        assertThatThrownBy(() -> refundRequestedConsumerService.consume(unsupportedVersion))
                .isInstanceOf(KafkaEventProcessingException.class);

        assertThat(refundRepository.findById(refund.getId()).orElseThrow().getStatus()).isEqualTo(RefundStatus.REQUESTED);
        assertThat(consumed(RefundRequestedConsumerService.CONSUMER_NAME, missingEventId)).isZero();
        assertThat(consumed(RefundRequestedConsumerService.CONSUMER_NAME, mismatchEventId)).isZero();
        assertThat(consumed(RefundRequestedConsumerService.CONSUMER_NAME, versionEventId)).isZero();
    }

    @Test
    void listsOnlyOwnNotificationsWithPagingRules() {
        Confirmed first = payFixture("알림조회1");
        Confirmed second = payFixture("알림조회2");
        publish("RESERVATION_CONFIRMED", first.reservationId());
        publish("RESERVATION_CONFIRMED", second.reservationId());
        await(() -> notificationRepository.findAll().size() >= 2);

        NotificationPageResponse mine = listNotifications(first.token(), null, null);
        assertThat(mine.page()).isZero();
        assertThat(mine.size()).isEqualTo(10);
        assertThat(mine.content()).isNotEmpty();
        assertThat(mine.content()).allMatch(item -> item.message().contains(String.valueOf(first.reservationId()))
                || item.message().contains("예약번호"));
        assertThat(mine.content()).noneMatch(item -> item.message().contains("예약번호 " + second.reservationId()));

        NotificationPageResponse other = listNotifications(second.token(), 0, 10);
        assertThat(other.content()).noneMatch(item -> item.message().contains("예약번호 " + first.reservationId()));

        HttpClientErrorException negative = org.junit.jupiter.api.Assertions.assertThrows(
                HttpClientErrorException.class,
                () -> listNotifications(first.token(), -1, 10)
        );
        assertThat(negative.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(negative.getResponseBodyAs(ErrorResponse.class).code()).isEqualTo("INVALID_REQUEST");

        NotificationPageResponse zeroSize = listNotifications(first.token(), 0, 0);
        assertThat(zeroSize.size()).isEqualTo(10);
        NotificationPageResponse oversize = listNotifications(first.token(), 0, 101);
        assertThat(oversize.size()).isEqualTo(100);
    }

    @Test
    void sortsNotificationsNewestFirstAndHonorsPageBoundary() {
        Confirmed confirmed = payFixture("알림정렬");
        Long userId = jdbcTemplate.queryForObject(
                "SELECT user_id FROM reservations WHERE id = ?",
                Long.class,
                confirmed.reservationId()
        );
        Instant base = databaseNow();
        for (int i = 0; i < 12; i++) {
            jdbcTemplate.update(
                    "INSERT INTO notifications (user_id, event_id, message, created_at) VALUES (?, ?, ?, ?)",
                    userId,
                    UUID.randomUUID(),
                    "정렬알림-" + i,
                    java.sql.Timestamp.from(base.plusSeconds(i))
            );
        }

        NotificationPageResponse page0 = listNotifications(confirmed.token(), 0, 10);
        NotificationPageResponse page1 = listNotifications(confirmed.token(), 1, 10);
        assertThat(page0.content()).hasSize(10);
        assertThat(page0.content().get(0).message()).isEqualTo("정렬알림-11");
        assertThat(page0.content().get(9).message()).isEqualTo("정렬알림-2");
        assertThat(page1.content()).hasSize(2);
        assertThat(page1.content().get(0).message()).isEqualTo("정렬알림-1");
        assertThat(page1.totalElements()).isEqualTo(12);
    }

    @Test
    void paymentToNotificationEndToEnd() {
        Confirmed confirmed = payFixture("결제E2E");
        publish("RESERVATION_CONFIRMED", confirmed.reservationId());
        await(() -> notificationRepository.findAll().stream()
                .anyMatch(n -> n.getMessage().contains("예약번호 " + confirmed.reservationId())));
        assertThat(outboxEventRepository.findAll().stream()
                .filter(event -> confirmed.reservationId().equals(event.getAggregateId()))
                .findFirst()
                .orElseThrow()
                .getPublishStatus()).isEqualTo(OutboxPublishStatus.PUBLISHED);
    }

    @Test
    void cancelToRefundCompletedEndToEnd() {
        Confirmed confirmed = payFixture("취소E2E");
        cancel(confirmed.token(), confirmed.reservationId(), "cancel-e2e-" + confirmed.reservationId());
        publish("REFUND_REQUESTED", confirmed.reservationId());
        await(() -> refundRepository.findByReservationId(confirmed.reservationId()).orElseThrow().getStatus()
                == RefundStatus.COMPLETED);
        assertThat(refundRepository.findByReservationId(confirmed.reservationId()).orElseThrow().getCompletedAt())
                .isNotNull();
    }

    @Test
    void keepsRefundRequestedWhileKafkaPausedThenCompletesAfterRecovery() throws Exception {
        Confirmed confirmed = payFixture("카프카복구환불");
        pauseKafka();
        try {
            cancel(confirmed.token(), confirmed.reservationId(), "cancel-pause-" + confirmed.reservationId());
            outboxPublisherService.publishDueEvents();
            assertThat(refundRepository.findByReservationId(confirmed.reservationId()).orElseThrow().getStatus())
                    .isEqualTo(RefundStatus.REQUESTED);
        } finally {
            unpauseKafka();
        }

        jdbcTemplate.update("""
                UPDATE outbox_events
                SET next_attempt_at = clock_timestamp()
                WHERE event_type = 'REFUND_REQUESTED' AND aggregate_id = ?
                """, confirmed.reservationId());
        outboxPublisherService.publishDueEvents();
        await(() -> refundRepository.findByReservationId(confirmed.reservationId()).orElseThrow().getStatus()
                == RefundStatus.COMPLETED);
    }

    private Confirmed payFixture(String label) {
        Fixture fixture = salesOpenFixture(label);
        String token = userToken(label);
        HoldResponse held = hold(token, fixture.gameId(), fixture.saleSeatIds().get(0));
        CardResponse card = registerCard(token);
        pay(token, held.reservationId(), card.id(), "pay-" + held.reservationId());
        return new Confirmed(token, held.reservationId());
    }

    private OutboxEvent publish(String eventType, Long reservationId) {
        outboxPublisherService.publishDueEvents();
        OutboxEvent event = findOutbox(eventType, reservationId);
        assertThat(event.getPublishStatus()).isEqualTo(OutboxPublishStatus.PUBLISHED);
        return event;
    }

    private void send(OutboxEvent event) {
        kafkaTemplate.send(
                OutboxEventEnvelope.topicOf(event, new OutboxPublisherProperties()),
                String.valueOf(event.getAggregateId()),
                envelopeOf(event)
        ).join();
    }

    private String envelopeOf(OutboxEvent event) {
        return OutboxEventEnvelope.toJson(event);
    }

    private String envelope(UUID eventId, String eventType, int version, long aggregateId, String payload) {
        return "{"
                + "\"eventId\":\"" + eventId + "\","
                + "\"eventType\":\"" + eventType + "\","
                + "\"eventVersion\":" + version + ","
                + "\"occurredAt\":\"2026-12-20T12:00:00Z\","
                + "\"aggregateType\":\"RESERVATION\","
                + "\"aggregateId\":" + aggregateId + ","
                + "\"payload\":" + payload
                + "}";
    }

    private OutboxEvent findOutbox(String eventType, Long aggregateId) {
        return outboxEventRepository.findAll().stream()
                .filter(event -> eventType.equals(event.getEventType()) && aggregateId.equals(event.getAggregateId()))
                .findFirst()
                .orElseThrow();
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

    private NotificationPageResponse listNotifications(String token, Integer page, Integer size) {
        StringBuilder uri = new StringBuilder("/api/v1/notifications");
        String sep = "?";
        if (page != null) {
            uri.append(sep).append("page=").append(page);
            sep = "&";
        }
        if (size != null) {
            uri.append(sep).append("size=").append(size);
        }
        return client.get()
                .uri(uri.toString())
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .retrieve()
                .body(NotificationPageResponse.class);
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

    private void awaitLatch(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    private void stopListeners() {
        listenerRegistry.getListenerContainers().forEach(container -> container.stop());
    }

    private void startListeners() {
        listenerRegistry.getListenerContainers().forEach(container -> {
            if (!container.isRunning()) {
                container.start();
            }
        });
    }

    private void pauseKafka() {
        KAFKA.getDockerClient().pauseContainerCmd(KAFKA.getContainerId()).exec();
    }

    private void unpauseKafka() throws InterruptedException {
        KAFKA.getDockerClient().unpauseContainerCmd(KAFKA.getContainerId()).exec();
        Thread.sleep(1000);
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
        Long stadiumId = createStadium("컨슈머장-" + suffix);
        Long saleSectionId = createSection(stadiumId, "S01", "판매 구역");
        registerSeats(stadiumId, "S01", "A", 1, 2);
        Long homeTeamId = createTeam("컨슈머홈-" + suffix);
        Long awayTeamId = createTeam("컨슈머원정-" + suffix);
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
                .body(new RegisterCardRequest("컨슈머카드", VISA_NUMBER, todayKst().plusYears(2), CardBrand.VISA))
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
