package com.baseball.ticket.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.baseball.ticket.game.Game;
import com.baseball.ticket.game.GameRepository;
import com.baseball.ticket.game.GameSeat;
import com.baseball.ticket.game.GameSeatRepository;
import com.baseball.ticket.game.GameSectionPrice;
import com.baseball.ticket.game.GameSectionPriceId;
import com.baseball.ticket.game.GameSectionPriceRepository;
import com.baseball.ticket.notification.Notification;
import com.baseball.ticket.notification.NotificationRepository;
import com.baseball.ticket.outbox.ConsumedEvent;
import com.baseball.ticket.outbox.ConsumedEventId;
import com.baseball.ticket.outbox.ConsumedEventRepository;
import com.baseball.ticket.outbox.FailedConsumerEvent;
import com.baseball.ticket.outbox.FailedConsumerEventRepository;
import com.baseball.ticket.outbox.KafkaConsumerErrorType;
import com.baseball.ticket.outbox.OutboxEvent;
import com.baseball.ticket.outbox.OutboxEventRepository;
import com.baseball.ticket.outbox.OutboxPublishStatus;
import com.baseball.ticket.payment.CardBrand;
import com.baseball.ticket.payment.IdempotencyKey;
import com.baseball.ticket.payment.IdempotencyKeyRepository;
import com.baseball.ticket.payment.IdempotencyOperationType;
import com.baseball.ticket.payment.Payment;
import com.baseball.ticket.payment.PaymentRepository;
import com.baseball.ticket.payment.PaymentStatus;
import com.baseball.ticket.payment.TestCard;
import com.baseball.ticket.payment.TestCardRepository;
import com.baseball.ticket.refund.Refund;
import com.baseball.ticket.refund.RefundRepository;
import com.baseball.ticket.reservation.Reservation;
import com.baseball.ticket.reservation.ReservationRepository;
import com.baseball.ticket.reservation.ReservationStatus;
import com.baseball.ticket.seat.Seat;
import com.baseball.ticket.seat.SeatRepository;
import com.baseball.ticket.stadium.Section;
import com.baseball.ticket.stadium.SectionRepository;
import com.baseball.ticket.stadium.Stadium;
import com.baseball.ticket.stadium.StadiumRepository;
import com.baseball.ticket.support.IntegrationTestContainers;
import com.baseball.ticket.team.Team;
import com.baseball.ticket.team.TeamRepository;
import com.baseball.ticket.user.User;
import com.baseball.ticket.user.UserRepository;
import com.baseball.ticket.user.UserRole;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
class JpaEntityRepositoryIT {

    @Container
    static final PostgreSQLContainer POSTGRES = IntegrationTestContainers.postgres();

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", POSTGRES::getDriverClassName);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
    }

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private UserRepository userRepository;
    @Autowired
    private StadiumRepository stadiumRepository;
    @Autowired
    private TeamRepository teamRepository;
    @Autowired
    private SectionRepository sectionRepository;
    @Autowired
    private SeatRepository seatRepository;
    @Autowired
    private GameRepository gameRepository;
    @Autowired
    private GameSectionPriceRepository gameSectionPriceRepository;
    @Autowired
    private GameSeatRepository gameSeatRepository;
    @Autowired
    private ReservationRepository reservationRepository;
    @Autowired
    private TestCardRepository testCardRepository;
    @Autowired
    private PaymentRepository paymentRepository;
    @Autowired
    private RefundRepository refundRepository;
    @Autowired
    private OutboxEventRepository outboxEventRepository;
    @Autowired
    private ConsumedEventRepository consumedEventRepository;
    @Autowired
    private NotificationRepository notificationRepository;
    @Autowired
    private IdempotencyKeyRepository idempotencyKeyRepository;
    @Autowired
    private FailedConsumerEventRepository failedConsumerEventRepository;

    @Test
    void seedsKboStadiumsTeamsAndHomeMappingsWithoutGames() {
        List<Stadium> stadiums = stadiumRepository.findAll();
        List<Team> teams = teamRepository.findAll();

        assertThat(stadiums).hasSize(9);
        assertThat(teams).hasSize(10);
        assertThat(stadiums.stream().mapToInt(Stadium::getReferenceCapacity).sum()).isEqualTo(184_278);

        // Games and game_seats must NOT be auto-seeded
        assertThat(gameRepository.count()).isZero();
        assertThat(gameSeatRepository.count()).isZero();

        Map<Long, Stadium> stadiumById = stadiums.stream()
                .collect(Collectors.toMap(Stadium::getId, s -> s));

        Map<String, String> teamToStadiumName = teams.stream()
                .collect(Collectors.toMap(Team::getName, t -> stadiumById.get(t.getHomeStadiumId()).getName()));

        assertThat(teamToStadiumName).containsExactlyInAnyOrderEntriesOf(Map.of(
                "삼성 라이온즈", "대구 삼성 라이온즈 파크",
                "LG 트윈스", "서울 잠실야구장",
                "두산 베어스", "서울 잠실야구장",
                "롯데 자이언츠", "사직 야구장",
                "SSG 랜더스", "인천 SSG 랜더스필드",
                "KIA 타이거즈", "광주-기아 챔피언스 필드",
                "KT 위즈", "수원 케이티 위즈 파크",
                "NC 다이노스", "창원NC파크",
                "한화 이글스", "대전 한화생명 볼파크",
                "키움 히어로즈", "고척 스카이돔"
        ));

        Stadium jamsil = stadiumRepository.findByNameAndCity("서울 잠실야구장", "서울").orElseThrow();
        assertThat(jamsil.getReferenceCapacity()).isEqualTo(23_750);
        assertThat(teamRepository.findAllByHomeStadiumId(jamsil.getId()))
                .extracting(Team::getName)
                .containsExactlyInAnyOrder("LG 트윈스", "두산 베어스");
    }

    @Test
    void seedsVirtualSectionsAndNinetyThousandSeatsMatchingBo02() {
        // Total counts
        assertThat(sectionRepository.count()).isEqualTo(90L);
        assertThat(seatRepository.count()).isEqualTo(90_000L);
        assertThat(gameRepository.count()).isZero();
        assertThat(gameSeatRepository.count()).isZero();

        // Each stadium has 10 sections (S01~S10, 테스트 구역 01~10) and 10,000 seats
        @SuppressWarnings("unchecked")
        List<Object[]> stadiumStats = entityManager.createNativeQuery("""
                SELECT s.id, COUNT(DISTINCT sec.id), COUNT(st.id)
                FROM stadiums s
                JOIN sections sec ON sec.stadium_id = s.id
                JOIN seats st ON st.section_id = sec.id
                GROUP BY s.id
                """).getResultList();
        assertThat(stadiumStats).hasSize(9);
        for (Object[] row : stadiumStats) {
            assertThat(((Number) row[1]).longValue()).isEqualTo(10L);
            assertThat(((Number) row[2]).longValue()).isEqualTo(10_000L);
        }

        // Verify section codes S01~S10 and names 테스트 구역 01~10 on a stadium
        Stadium jamsil = stadiumRepository.findByNameAndCity("서울 잠실야구장", "서울").orElseThrow();
        List<Section> jamsilSections = sectionRepository.findAllByStadiumIdOrderByCodeAsc(jamsil.getId());
        assertThat(jamsilSections)
                .extracting(Section::getCode)
                .containsExactly("S01", "S02", "S03", "S04", "S05", "S06", "S07", "S08", "S09", "S10");
        assertThat(jamsilSections)
                .extracting(Section::getName)
                .containsExactly(
                        "테스트 구역 01", "테스트 구역 02", "테스트 구역 03", "테스트 구역 04", "테스트 구역 05",
                        "테스트 구역 06", "테스트 구역 07", "테스트 구역 08", "테스트 구역 09", "테스트 구역 10"
                );

        // Each section has 20 distinct rows (A~T) and 1,000 seats
        Number badSections = (Number) entityManager.createNativeQuery("""
                SELECT COUNT(*) FROM (
                    SELECT section_id
                    FROM seats
                    GROUP BY section_id
                    HAVING COUNT(*) <> 1000
                        OR COUNT(DISTINCT row_label) <> 20
                        OR MIN(row_label) <> 'A'
                        OR MAX(row_label) <> 'T'
                ) t
                """).getSingleResult();
        assertThat(badSections.longValue()).isZero();

        // Each (section_id, row_label) has 50 seats numbered 1..50
        Number badRows = (Number) entityManager.createNativeQuery("""
                SELECT COUNT(*) FROM (
                    SELECT section_id, row_label
                    FROM seats
                    GROUP BY section_id, row_label
                    HAVING COUNT(*) <> 50
                        OR MIN(seat_number) <> 1
                        OR MAX(seat_number) <> 50
                ) t
                """).getSingleResult();
        assertThat(badRows.longValue()).isZero();

        // No duplicate seats
        Number duplicateSeats = (Number) entityManager.createNativeQuery("""
                SELECT COUNT(*) FROM (
                    SELECT section_id, row_label, seat_number
                    FROM seats
                    GROUP BY section_id, row_label, seat_number
                    HAVING COUNT(*) > 1
                ) t
                """).getSingleResult();
        assertThat(duplicateSeats.longValue()).isZero();
    }

    @Test
    void persistsAndQueriesAllEntitiesIncludingCompositeKeysJsonbUuidAndLocks() {
        User user = userRepository.save(new User("fan@test.com", "hashed-pw", UserRole.USER));
        assertThat(userRepository.findByEmail("fan@test.com")).isPresent();
        assertThat(userRepository.findByIdForUpdate(user.getId())).isPresent();

        Stadium jamsil = stadiumRepository.findByNameAndCity("서울 잠실야구장", "서울").orElseThrow();
        assertThat(stadiumRepository.findByIdForUpdate(jamsil.getId())).isPresent();

        Team lg = teamRepository.findByName("LG 트윈스").orElseThrow();
        Team doosan = teamRepository.findByName("두산 베어스").orElseThrow();
        assertThat(teamRepository.findByIdForUpdate(lg.getId())).isPresent();

        Section section = sectionRepository.save(new Section(jamsil.getId(), "IN-A", "내야 A"));
        Seat seat = seatRepository.save(new Seat(section.getId(), "1", 1));

        Instant startsAt = Instant.parse("2026-11-20T09:30:00Z");      // 2026-11-20 18:30 KST
        Instant salesStartsAt = Instant.parse("2026-11-12T15:00:00Z"); // 2026-11-13 00:00 KST
        Game game = gameRepository.save(new Game(lg.getId(), doosan.getId(), jamsil.getId(), startsAt, salesStartsAt));

        GameSectionPrice price = gameSectionPriceRepository.save(
                new GameSectionPrice(game.getId(), jamsil.getId(), section.getId(), 20_000)
        );
        GameSeat gameSeat = gameSeatRepository.save(new GameSeat(game.getId(), section.getId(), seat.getId()));
        assertThat(gameSeatRepository.findByIdForUpdate(gameSeat.getId())).isPresent();

        Instant heldAt = Instant.parse("2026-11-13T00:00:00Z");
        Instant holdExpiresAt = heldAt.plusSeconds(300);
        Reservation reservation = reservationRepository.save(
                new Reservation(user.getId(), game.getId(), gameSeat.getId(), price.getPrice(), heldAt, holdExpiresAt)
        );
        assertThat(reservationRepository.findByIdForUpdate(reservation.getId())).isPresent();
        assertThat(reservationRepository.findByUserIdAndGameIdAndStatusIn(
                user.getId(), game.getId(), List.of(ReservationStatus.HELD, ReservationStatus.CONFIRMED)
        )).isPresent();
        assertThat(reservationRepository.findByGameSeatIdAndStatusIn(
                gameSeat.getId(), List.of(ReservationStatus.HELD, ReservationStatus.CONFIRMED)
        )).isPresent();

        TestCard card = testCardRepository.save(
                new TestCard(user.getId(), "내 카드", "1234", LocalDate.of(2028, 12, 31), CardBrand.VISA)
        );
        Payment payment = paymentRepository.save(new Payment(
                reservation.getId(), card.getId(), user.getId(), 20_000,
                PaymentStatus.SUCCEEDED, null, heldAt.plusSeconds(30)
        ));
        Refund refund = refundRepository.save(new Refund(payment.getId(), reservation.getId(), heldAt.plusSeconds(60)));
        IdempotencyKey idempotencyKey = idempotencyKeyRepository.save(new IdempotencyKey(
                "idem-key-1", user.getId(), reservation.getId(),
                IdempotencyOperationType.PAYMENT, "a".repeat(64)
        ));

        UUID eventId = UUID.randomUUID();
        OutboxEvent outboxEvent = outboxEventRepository.save(new OutboxEvent(
                eventId, "RESERVATION_CONFIRMED", "RESERVATION", reservation.getId(),
                "{\"reservationId\":" + reservation.getId() + "}", heldAt
        ));
        ConsumedEvent consumedEvent = consumedEventRepository.save(
                new ConsumedEvent("notification-consumer", eventId)
        );
        Notification n1 = notificationRepository.save(new Notification(user.getId(), eventId, "예매가 확정되었습니다."));
        Notification n2 = notificationRepository.save(new Notification(user.getId(), UUID.randomUUID(), "환불이 완료되었습니다."));
        FailedConsumerEvent failedConsumerEvent = failedConsumerEventRepository.save(new FailedConsumerEvent(
                "ticket.reservation-confirmed",
                0,
                3L,
                "reservation-confirmed-consumer",
                eventId,
                "{\"eventVersion\":2}",
                KafkaConsumerErrorType.UNSUPPORTED_EVENT_VERSION,
                "Unsupported event version: 2",
                heldAt
        ));

        entityManager.flush();
        entityManager.clear();

        // Reload and verify composite PK, JSONB, UUID, TEXT, ordering
        GameSectionPrice reloadedPrice = gameSectionPriceRepository
                .findById(new GameSectionPriceId(game.getId(), section.getId()))
                .orElseThrow();
        assertThat(reloadedPrice.getPrice()).isEqualTo(20_000);
        assertThat(reloadedPrice.isNew()).isFalse();

        OutboxEvent reloadedOutbox = outboxEventRepository.findById(outboxEvent.getId()).orElseThrow();
        assertThat(reloadedOutbox.getPayload()).contains("\"reservationId\"");
        assertThat(reloadedOutbox.getPublishStatus()).isEqualTo(OutboxPublishStatus.PENDING);
        assertThat(outboxEventRepository
                .findAllByPublishStatusAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAscCreatedAtAscIdAsc(
                        OutboxPublishStatus.PENDING, heldAt.plusSeconds(1), PageRequest.of(0, 10)
                )).hasSize(1);

        assertThat(consumedEventRepository.findById(new ConsumedEventId("notification-consumer", eventId))).isPresent();
        assertThat(consumedEventRepository.existsByIdConsumerNameAndIdEventId("notification-consumer", eventId)).isTrue();
        assertThat(failedConsumerEventRepository.findById(failedConsumerEvent.getId())).isPresent();
        assertThat(failedConsumerEventRepository.findByTopicAndPartitionIdAndRecordOffset(
                "ticket.reservation-confirmed", 0, 3L
        )).isPresent();
        assertThat(idempotencyKeyRepository.findByIdForUpdate(idempotencyKey.getId())).isPresent();
        assertThat(paymentRepository.findByReservationId(reservation.getId())).isPresent();
        assertThat(refundRepository.findByPaymentId(payment.getId())).isPresent();
        assertThat(refund.getId()).isPositive();

        Page<Notification> notifications = notificationRepository
                .findAllByUserIdOrderByCreatedAtDescIdDesc(user.getId(), PageRequest.of(0, 10));
        assertThat(notifications.getContent())
                .extracting(Notification::getId)
                .containsExactly(n2.getId(), n1.getId());
    }
}
