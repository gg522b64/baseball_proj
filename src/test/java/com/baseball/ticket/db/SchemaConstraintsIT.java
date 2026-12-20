package com.baseball.ticket.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.baseball.ticket.support.IntegrationTestContainers;

@Testcontainers(disabledWithoutDocker = true)
class SchemaConstraintsIT {

    @Container
    static final PostgreSQLContainer POSTGRES = IntegrationTestContainers.postgres();

    private static Flyway flyway;
    private static JdbcTemplate jdbc;

    @BeforeAll
    static void migrateSchema() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(),
                POSTGRES.getPassword()
        );
        dataSource.setDriverClassName(POSTGRES.getDriverClassName());

        flyway = Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .load();
        flyway.migrate();

        jdbc = new JdbcTemplate(dataSource);
    }

    @BeforeEach
    void cleanTables() {
        jdbc.execute("""
                TRUNCATE TABLE
                    idempotency_keys,
                    notifications,
                    failed_consumer_events,
                    consumed_events,
                    outbox_events,
                    refunds,
                    payments,
                    test_cards,
                    reservations,
                    game_seats,
                    game_section_prices,
                    games,
                    seats,
                    sections,
                    teams,
                    stadiums,
                    users
                RESTART IDENTITY CASCADE
                """);
    }

    @Test
    void flywayAppliesAllMigrationsAndIsIdempotent() {
        List<String> tables = jdbc.queryForList(
                """
                SELECT tablename
                FROM pg_tables
                WHERE schemaname = 'public' AND tablename <> 'flyway_schema_history'
                ORDER BY tablename
                """,
                String.class
        );

        assertThat(tables).containsExactlyInAnyOrder(
                "users",
                "stadiums",
                "teams",
                "sections",
                "seats",
                "games",
                "game_section_prices",
                "game_seats",
                "reservations",
                "test_cards",
                "payments",
                "refunds",
                "outbox_events",
                "consumed_events",
                "notifications",
                "idempotency_keys",
                "failed_consumer_events"
        );

        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }

    @Test
    void enforcesCoreUniquenessAndAllowsSharedHomeStadiumAndCrossStadiumSectionCode() {
        insertUser("a@test.com", "USER");
        assertThatThrownBy(() -> insertUser("a@test.com", "USER"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertUser("b@test.com", "OWNER"))
                .isInstanceOf(DataIntegrityViolationException.class);

        long jamsil = insertStadium("서울 잠실야구장", "서울", 23750);
        long gochuk = insertStadium("고척 스카이돔", "서울", 16000);
        assertThatThrownBy(() -> insertStadium("서울 잠실야구장", "서울", 23750))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Multiple teams can share Jamsil as home stadium
        insertTeam("LG 트윈스", jamsil);
        insertTeam("두산 베어스", jamsil);
        assertThatThrownBy(() -> insertTeam("LG 트윈스", gochuk))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Same section code allowed across different stadiums, blocked within same stadium
        long jamsilA = insertSection(jamsil, "A", "1루 내야");
        insertSection(gochuk, "A", "1루 내야");
        assertThatThrownBy(() -> insertSection(jamsil, "A", "중복 구역"))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Seat uniqueness and seat_number >= 1
        insertSeat(jamsilA, "1", 1);
        assertThatThrownBy(() -> insertSeat(jamsilA, "1", 1))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertSeat(jamsilA, "1", 0))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void enforcesGameSalesStartsAtKstMidnightSevenDaysBeforeAndDistinctTeams() {
        long jamsil = insertStadium("서울 잠실야구장", "서울", 23750);
        long lg = insertTeam("LG 트윈스", jamsil);
        long doosan = insertTeam("두산 베어스", jamsil);

        // Valid: 2026-11-20 18:30 KST -> 2026-11-13 00:00 KST
        insertGame(lg, doosan, jamsil, "2026-11-20T18:30:00+09:00", "2026-11-13T00:00:00+09:00");

        // Valid month boundary: 2026-11-03 18:30 KST -> 2026-10-27 00:00 KST
        insertGame(lg, doosan, jamsil, "2026-11-03T18:30:00+09:00", "2026-10-27T00:00:00+09:00");

        // Invalid: subtracting 168 hours instead of KST midnight
        assertThatThrownBy(() -> insertGame(
                lg, doosan, jamsil, "2026-11-21T18:30:00+09:00", "2026-11-14T18:30:00+09:00"
        )).isInstanceOf(DataIntegrityViolationException.class);

        // Invalid: home_team == away_team
        assertThatThrownBy(() -> insertGame(
                lg, lg, jamsil, "2026-11-22T18:30:00+09:00", "2026-11-15T00:00:00+09:00"
        )).isInstanceOf(DataIntegrityViolationException.class);

        // Invalid: duplicate (stadium_id, starts_at)
        assertThatThrownBy(() -> insertGame(
                doosan, lg, jamsil, "2026-11-20T18:30:00+09:00", "2026-11-13T00:00:00+09:00"
        )).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void enforcesCompositeForeignKeysAcrossStadiumSectionSeatAndGameSeat() {
        long jamsil = insertStadium("서울 잠실야구장", "서울", 23750);
        long gochuk = insertStadium("고척 스카이돔", "서울", 16000);
        long lg = insertTeam("LG 트윈스", jamsil);
        long doosan = insertTeam("두산 베어스", jamsil);

        long jamsilSecA = insertSection(jamsil, "A", "내야 A");
        long jamsilSecB = insertSection(jamsil, "B", "미판매 B");
        long gochukSecA = insertSection(gochuk, "A", "고척 A");

        long seatA1 = insertSeat(jamsilSecA, "1", 1);
        long seatB1 = insertSeat(jamsilSecB, "1", 1);

        long game1 = insertGame(lg, doosan, jamsil, "2026-11-20T18:30:00+09:00", "2026-11-13T00:00:00+09:00");
        long game2 = insertGame(lg, doosan, jamsil, "2026-11-21T18:30:00+09:00", "2026-11-14T00:00:00+09:00");

        // Selling section from another stadium is blocked
        assertThatThrownBy(() -> insertGameSectionPrice(game1, jamsil, gochukSecA, 15000))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Non-positive price is blocked
        assertThatThrownBy(() -> insertGameSectionPrice(game1, jamsil, jamsilSecA, 0))
                .isInstanceOf(DataIntegrityViolationException.class);

        insertGameSectionPrice(game1, jamsil, jamsilSecA, 15000);
        insertGameSectionPrice(game2, jamsil, jamsilSecA, 16000);

        // Valid game_seat for game1 and same physical seat for game2
        insertGameSeat(game1, jamsilSecA, seatA1);
        insertGameSeat(game2, jamsilSecA, seatA1);

        // Duplicate (game_id, seat_id) blocked
        assertThatThrownBy(() -> insertGameSeat(game1, jamsilSecA, seatA1))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Unsold section B cannot be added to game_seats
        assertThatThrownBy(() -> insertGameSeat(game1, jamsilSecB, seatB1))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Seat belonging to section B cannot be attached under section A
        assertThatThrownBy(() -> insertGameSeat(game1, jamsilSecA, seatB1))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void enforcesReservationGameMatchAndActivePartialUniqueIndexes() {
        long user1 = insertUser("u1@test.com", "USER");
        long user2 = insertUser("u2@test.com", "USER");
        long jamsil = insertStadium("서울 잠실야구장", "서울", 23750);
        long lg = insertTeam("LG 트윈스", jamsil);
        long doosan = insertTeam("두산 베어스", jamsil);
        long secA = insertSection(jamsil, "A", "내야 A");
        long seat1 = insertSeat(secA, "1", 1);
        long seat2 = insertSeat(secA, "1", 2);

        long game1 = insertGame(lg, doosan, jamsil, "2026-11-20T18:30:00+09:00", "2026-11-13T00:00:00+09:00");
        long game2 = insertGame(lg, doosan, jamsil, "2026-11-21T18:30:00+09:00", "2026-11-14T00:00:00+09:00");
        insertGameSectionPrice(game1, jamsil, secA, 15000);
        insertGameSectionPrice(game2, jamsil, secA, 15000);

        long gs1 = insertGameSeat(game1, secA, seat1);
        long gs2 = insertGameSeat(game1, secA, seat2);
        long gsGame2 = insertGameSeat(game2, secA, seat1);

        // Mismatched (game_seat_id, game_id) blocked
        assertThatThrownBy(() -> insertReservation(user1, game1, gsGame2, 15000, "HELD", null, null))
                .isInstanceOf(DataIntegrityViolationException.class);

        // First active HELD succeeds
        long res1 = insertReservation(user1, game1, gs1, 15000, "HELD", null, null);

        // Same user, same game, different seat active HELD blocked
        assertThatThrownBy(() -> insertReservation(user1, game1, gs2, 15000, "HELD", null, null))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Different user, same game_seat active HELD blocked
        assertThatThrownBy(() -> insertReservation(user2, game1, gs1, 15000, "HELD", null, null))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Once expired, history remains and new HELD is allowed for same user and same seat
        jdbc.update("UPDATE reservations SET status = 'EXPIRED' WHERE id = ?", res1);
        long res2 = insertReservation(user1, game1, gs1, 15000, "CONFIRMED",
                "2026-11-13T00:02:00+09:00", null);

        // Confirmed reservation also blocks additional active hold
        assertThatThrownBy(() -> insertReservation(user1, game1, gs2, 15000, "HELD", null, null))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Once cancelled, re-booking is allowed while preserving history
        jdbc.update("UPDATE reservations SET status = 'CANCELLED', cancelled_at = ?::timestamptz WHERE id = ?",
                "2026-11-13T00:10:00+09:00", res2);
        insertReservation(user2, game1, gs1, 15000, "HELD", null, null);
    }

    @Test
    void enforcesOwnershipForeignKeysOnPaymentsRefundsAndIdempotencyKeys() {
        long user1 = insertUser("u1@test.com", "USER");
        long user2 = insertUser("u2@test.com", "USER");
        long card1 = insertTestCard(user1, "u1 card", "1234", LocalDate.of(2028, 12, 31), "VISA");
        long card2 = insertTestCard(user2, "u2 card", "5678", LocalDate.of(2028, 12, 31), "MASTERCARD");

        long jamsil = insertStadium("서울 잠실야구장", "서울", 23750);
        long lg = insertTeam("LG 트윈스", jamsil);
        long doosan = insertTeam("두산 베어스", jamsil);
        long secA = insertSection(jamsil, "A", "내야 A");
        long seat1 = insertSeat(secA, "1", 1);
        long seat2 = insertSeat(secA, "1", 2);
        long game1 = insertGame(lg, doosan, jamsil, "2026-11-20T18:30:00+09:00", "2026-11-13T00:00:00+09:00");
        insertGameSectionPrice(game1, jamsil, secA, 15000);
        long gs1 = insertGameSeat(game1, secA, seat1);
        long gs2 = insertGameSeat(game1, secA, seat2);

        long res1 = insertReservation(user1, game1, gs1, 15000, "CONFIRMED", "2026-11-13T00:02:00+09:00", null);
        long res2 = insertReservation(user2, game1, gs2, 15000, "CONFIRMED", "2026-11-13T00:03:00+09:00", null);

        // Paying user1's reservation with user2's card is blocked
        assertThatThrownBy(() -> insertPayment(res1, card2, user1, 15000, "SUCCEEDED", null))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Paying user1's reservation as user2 is blocked
        assertThatThrownBy(() -> insertPayment(res1, card2, user2, 15000, "SUCCEEDED", null))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Valid payment
        long pay1 = insertPayment(res1, card1, user1, 15000, "SUCCEEDED", null);

        // Duplicate payment for same reservation blocked
        assertThatThrownBy(() -> insertPayment(res1, card1, user1, 15000, "SUCCEEDED", null))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Refund referencing mismatched reservation_id is blocked
        assertThatThrownBy(() -> insertRefund(pay1, res2, "REQUESTED", null))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Valid refund and duplicate refund blocked
        insertRefund(pay1, res1, "REQUESTED", null);
        assertThatThrownBy(() -> insertRefund(pay1, res1, "REQUESTED", null))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Idempotency key ownership check
        assertThatThrownBy(() -> insertIdempotencyKey(
                "key-wrong-owner", user2, res1, "PAYMENT", "a".repeat(64), "PROCESSING", null, null
        )).isInstanceOf(DataIntegrityViolationException.class);

        // Idempotency key expires_at must be next day 00:00 KST (not +24h)
        assertThatThrownBy(() -> insertIdempotencyKey(
                "key-bad-ttl", user1, res1, "PAYMENT", "a".repeat(64), "COMPLETED",
                "2026-11-13T14:30:00+09:00", "2026-11-14T14:30:00+09:00"
        )).isInstanceOf(DataIntegrityViolationException.class);

        // Valid KST next-day midnight retention
        insertIdempotencyKey(
                "key-valid", user1, res1, "PAYMENT", "a".repeat(64), "COMPLETED",
                "2026-11-13T14:30:00+09:00", "2026-11-14T00:00:00+09:00"
        );
    }

    @Test
    void enforcesOutboxConsumedEventAndNotificationIdempotency() {
        long user1 = insertUser("u1@test.com", "USER");
        UUID event1 = UUID.randomUUID();
        UUID event2 = UUID.randomUUID();
        UUID externalEvent = UUID.randomUUID();

        jdbc.update(
                """
                INSERT INTO outbox_events (id, event_type, aggregate_type, aggregate_id, payload)
                VALUES (?, 'RESERVATION_CONFIRMED', 'RESERVATION', 100, '{"reservationId":100}'::jsonb)
                """,
                event1
        );

        // Duplicate (event_type, aggregate_type, aggregate_id) blocked
        assertThatThrownBy(() -> jdbc.update(
                """
                INSERT INTO outbox_events (id, event_type, aggregate_type, aggregate_id, payload)
                VALUES (?, 'RESERVATION_CONFIRMED', 'RESERVATION', 100, '{"reservationId":100}'::jsonb)
                """,
                event2
        )).isInstanceOf(DataIntegrityViolationException.class);

        // consumed_events allows independent event_id (no FK to outbox_events) and blocks duplicate per consumer
        jdbc.update("INSERT INTO consumed_events (consumer_name, event_id) VALUES ('notification-consumer', ?)", externalEvent);
        jdbc.update("INSERT INTO consumed_events (consumer_name, event_id) VALUES ('refund-consumer', ?)", externalEvent);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO consumed_events (consumer_name, event_id) VALUES ('notification-consumer', ?)", externalEvent
        )).isInstanceOf(DataIntegrityViolationException.class);

        // notifications blocks duplicate event_id
        jdbc.update("INSERT INTO notifications (user_id, event_id, message) VALUES (?, ?, '예매 완료')", user1, event1);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO notifications (user_id, event_id, message) VALUES (?, ?, '중복 알림')", user1, event1
        )).isInstanceOf(DataIntegrityViolationException.class);

        jdbc.update("""
                INSERT INTO failed_consumer_events (
                    topic, partition_id, record_offset, consumer_name, payload,
                    error_type, error_reason, attempt_count, status, first_failed_at, reprocess_status
                ) VALUES (
                    'ticket.reservation-confirmed', 0, 7, 'reservation-confirmed-consumer', '{bad',
                    'INVALID_ENVELOPE', 'Kafka event is not valid JSON', 1, 'RETRYING', now(), 'NONE'
                )
                """);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO failed_consumer_events (
                    topic, partition_id, record_offset, consumer_name, payload,
                    error_type, error_reason, attempt_count, status, first_failed_at, reprocess_status
                ) VALUES (
                    'ticket.reservation-confirmed', 0, 7, 'reservation-confirmed-consumer', '{bad',
                    'INVALID_ENVELOPE', 'duplicate', 1, 'RETRYING', now(), 'NONE'
                )
                """)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void enforcesIdempotencyKeyGlobalUniquenessStatusChecksAndReuseAfterDeletion() {
        long user1 = insertUser("u1@test.com", "USER");
        long user2 = insertUser("u2@test.com", "USER");
        long jamsil = insertStadium("서울 잠실야구장", "서울", 23750);
        long lg = insertTeam("LG 트윈스", jamsil);
        long doosan = insertTeam("두산 베어스", jamsil);
        long secA = insertSection(jamsil, "A", "내야 A");
        long seat1 = insertSeat(secA, "1", 1);
        long seat2 = insertSeat(secA, "1", 2);
        long game1 = insertGame(lg, doosan, jamsil, "2026-11-20T18:30:00+09:00", "2026-11-13T00:00:00+09:00");
        insertGameSectionPrice(game1, jamsil, secA, 15000);
        long gs1 = insertGameSeat(game1, secA, seat1);
        long gs2 = insertGameSeat(game1, secA, seat2);
        long res1 = insertReservation(user1, game1, gs1, 15000, "CONFIRMED", "2026-11-13T00:02:00+09:00", null);
        long res2 = insertReservation(user2, game1, gs2, 15000, "CONFIRMED", "2026-11-13T00:03:00+09:00", null);

        // PROCESSING with non-null completed_at or expires_at is blocked
        assertThatThrownBy(() -> insertIdempotencyKey(
                "key-proc-bad", user1, res1, "PAYMENT", "a".repeat(64), "PROCESSING",
                "2026-11-13T10:00:00+09:00", null
        )).isInstanceOf(DataIntegrityViolationException.class);

        // Global uniqueness across users and operation types
        insertIdempotencyKey("global-key-1", user1, res1, "PAYMENT", "a".repeat(64), "PROCESSING", null, null);
        assertThatThrownBy(() -> insertIdempotencyKey(
                "global-key-1", user2, res2, "CANCELLATION", "b".repeat(64), "PROCESSING", null, null
        )).isInstanceOf(DataIntegrityViolationException.class);

        // Once expired row is deleted, same string key can be reused
        jdbc.update("DELETE FROM idempotency_keys WHERE idempotency_key = ?", "global-key-1");
        insertIdempotencyKey(
                "global-key-1", user2, res2, "CANCELLATION", "b".repeat(64), "COMPLETED",
                "2026-11-14T01:00:00+09:00", "2026-11-15T00:00:00+09:00"
        );
    }

    @Test
    void enforcesReservationTimestampChecksAndAllowsReholdAfterPaymentFailed() {
        long user1 = insertUser("u1@test.com", "USER");
        long jamsil = insertStadium("서울 잠실야구장", "서울", 23750);
        long lg = insertTeam("LG 트윈스", jamsil);
        long doosan = insertTeam("두산 베어스", jamsil);
        long secA = insertSection(jamsil, "A", "내야 A");
        long seat1 = insertSeat(secA, "1", 1);
        long game1 = insertGame(lg, doosan, jamsil, "2026-11-20T18:30:00+09:00", "2026-11-13T00:00:00+09:00");
        insertGameSectionPrice(game1, jamsil, secA, 15000);
        long gs1 = insertGameSeat(game1, secA, seat1);

        // hold_expires_at <= held_at blocked
        assertThatThrownBy(() -> jdbc.update(
                """
                INSERT INTO reservations (
                    user_id, game_id, game_seat_id, price_snapshot, status, held_at, hold_expires_at
                ) VALUES (
                    ?, ?, ?, 15000, 'HELD',
                    '2026-11-13T00:05:00+09:00'::timestamptz,
                    '2026-11-13T00:05:00+09:00'::timestamptz
                )
                """,
                user1, game1, gs1
        )).isInstanceOf(DataIntegrityViolationException.class);

        // CONFIRMED without confirmed_at blocked
        assertThatThrownBy(() -> insertReservation(user1, game1, gs1, 15000, "CONFIRMED", null, null))
                .isInstanceOf(DataIntegrityViolationException.class);

        // HELD with confirmed_at blocked
        assertThatThrownBy(() -> insertReservation(user1, game1, gs1, 15000, "HELD", "2026-11-13T00:01:00+09:00", null))
                .isInstanceOf(DataIntegrityViolationException.class);

        // CANCELLED with cancelled_at < confirmed_at blocked
        assertThatThrownBy(() -> insertReservation(
                user1, game1, gs1, 15000, "CANCELLED",
                "2026-11-13T00:03:00+09:00", "2026-11-13T00:02:00+09:00"
        )).isInstanceOf(DataIntegrityViolationException.class);

        // PAYMENT_FAILED preserves history and allows new HELD on same user and seat
        long failedRes = insertReservation(user1, game1, gs1, 15000, "HELD", null, null);
        jdbc.update("UPDATE reservations SET status = 'PAYMENT_FAILED' WHERE id = ?", failedRes);
        long retryRes = insertReservation(user1, game1, gs1, 15000, "HELD", null, null);
        assertThat(retryRes).isNotEqualTo(failedRes);
    }

    @Test
    void enforcesPaymentAndRefundStatusAndFailureReasonChecks() {
        long user1 = insertUser("u1@test.com", "USER");
        long card1 = insertTestCard(user1, "main", "1234", LocalDate.of(2028, 12, 31), "VISA");
        long jamsil = insertStadium("서울 잠실야구장", "서울", 23750);
        long lg = insertTeam("LG 트윈스", jamsil);
        long doosan = insertTeam("두산 베어스", jamsil);
        long secA = insertSection(jamsil, "A", "내야 A");
        long seat1 = insertSeat(secA, "1", 1);
        long game1 = insertGame(lg, doosan, jamsil, "2026-11-20T18:30:00+09:00", "2026-11-13T00:00:00+09:00");
        insertGameSectionPrice(game1, jamsil, secA, 15000);
        long gs1 = insertGameSeat(game1, secA, seat1);
        long res1 = insertReservation(user1, game1, gs1, 15000, "CONFIRMED", "2026-11-13T00:02:00+09:00", null);

        // SUCCEEDED with failure_reason blocked
        assertThatThrownBy(() -> insertPayment(res1, card1, user1, 15000, "SUCCEEDED", "should be null"))
                .isInstanceOf(DataIntegrityViolationException.class);

        // FAILED without failure_reason or blank reason blocked
        assertThatThrownBy(() -> insertPayment(res1, card1, user1, 15000, "FAILED", null))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertPayment(res1, card1, user1, 15000, "FAILED", "   "))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Non-positive amount blocked
        assertThatThrownBy(() -> insertPayment(res1, card1, user1, 0, "SUCCEEDED", null))
                .isInstanceOf(DataIntegrityViolationException.class);

        long pay1 = insertPayment(res1, card1, user1, 15000, "SUCCEEDED", null);

        // Refund REQUESTED with completed_at blocked
        assertThatThrownBy(() -> insertRefund(pay1, res1, "REQUESTED", OffsetDateTime.parse("2026-11-13T01:00:00+09:00")))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Refund COMPLETED without completed_at blocked
        assertThatThrownBy(() -> insertRefund(pay1, res1, "COMPLETED", null))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Refund COMPLETED with completed_at < requested_at blocked
        assertThatThrownBy(() -> jdbc.update(
                """
                INSERT INTO refunds (payment_id, reservation_id, status, requested_at, completed_at)
                VALUES (
                    ?, ?, 'COMPLETED',
                    '2026-11-13T02:00:00+09:00'::timestamptz,
                    '2026-11-13T01:59:00+09:00'::timestamptz
                )
                """,
                pay1, res1
        )).isInstanceOf(DataIntegrityViolationException.class);

        // Valid COMPLETED refund succeeds
        jdbc.update(
                """
                INSERT INTO refunds (payment_id, reservation_id, status, requested_at, completed_at)
                VALUES (
                    ?, ?, 'COMPLETED',
                    '2026-11-13T02:00:00+09:00'::timestamptz,
                    '2026-11-13T02:01:00+09:00'::timestamptz
                )
                """,
                pay1, res1
        );
    }

    @Test
    void enforcesTestCardOutboxChecksAndNullableFieldBoundaries() {
        long user1 = insertUser("u1@test.com", "USER");

        // Nullable fields allowed by business policy: reference_capacity NULL, home_stadium_id NULL
        long stadiumWithoutCapacity = insertStadium("신규 야구장", "세종", null);
        assertThat(stadiumWithoutCapacity).isPositive();
        long teamWithoutHome = insertTeam("신규 구단", null);
        assertThat(teamWithoutHome).isPositive();

        // reference_capacity <= 0 blocked
        assertThatThrownBy(() -> insertStadium("잘못된 야구장", "세종", 0))
                .isInstanceOf(DataIntegrityViolationException.class);

        // test_cards CHECKs: non-digit last4, wrong length, unsupported brand, blank alias
        assertThatThrownBy(() -> insertTestCard(user1, "bad1", "12ab", LocalDate.of(2028, 12, 31), "VISA"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertTestCard(user1, "bad2", "123", LocalDate.of(2028, 12, 31), "VISA"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertTestCard(user1, "bad3", "1234", LocalDate.of(2028, 12, 31), "AMEX"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertTestCard(user1, "   ", "1234", LocalDate.of(2028, 12, 31), "VISA"))
                .isInstanceOf(DataIntegrityViolationException.class);

        // outbox_events CHECKs: PENDING with published_at, PUBLISHED without published_at, negative attempt_count
        assertThatThrownBy(() -> jdbc.update(
                """
                INSERT INTO outbox_events (id, event_type, aggregate_type, aggregate_id, payload, publish_status, published_at)
                VALUES (?, 'REFUND_REQUESTED', 'REFUND', 1, '{}'::jsonb, 'PENDING', now())
                """,
                UUID.randomUUID()
        )).isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbc.update(
                """
                INSERT INTO outbox_events (id, event_type, aggregate_type, aggregate_id, payload, publish_status, published_at)
                VALUES (?, 'REFUND_REQUESTED', 'REFUND', 2, '{}'::jsonb, 'PUBLISHED', NULL)
                """,
                UUID.randomUUID()
        )).isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbc.update(
                """
                INSERT INTO outbox_events (id, event_type, aggregate_type, aggregate_id, payload, attempt_count)
                VALUES (?, 'REFUND_REQUESTED', 'REFUND', 3, '{}'::jsonb, -1)
                """,
                UUID.randomUUID()
        )).isInstanceOf(DataIntegrityViolationException.class);
    }

    private long insertUser(String email, String role) {
        return jdbc.queryForObject(
                "INSERT INTO users (email, password_hash, role) VALUES (?, 'hashed', ?) RETURNING id",
                Long.class,
                email,
                role
        );
    }

    private long insertStadium(String name, String city, Integer capacity) {
        return jdbc.queryForObject(
                "INSERT INTO stadiums (name, city, reference_capacity) VALUES (?, ?, ?) RETURNING id",
                Long.class,
                name,
                city,
                capacity
        );
    }

    private long insertTeam(String name, Long homeStadiumId) {
        return jdbc.queryForObject(
                "INSERT INTO teams (name, home_stadium_id) VALUES (?, ?) RETURNING id",
                Long.class,
                name,
                homeStadiumId
        );
    }

    private long insertSection(long stadiumId, String code, String name) {
        return jdbc.queryForObject(
                "INSERT INTO sections (stadium_id, code, name) VALUES (?, ?, ?) RETURNING id",
                Long.class,
                stadiumId,
                code,
                name
        );
    }

    private long insertSeat(long sectionId, String rowLabel, int seatNumber) {
        return jdbc.queryForObject(
                "INSERT INTO seats (section_id, row_label, seat_number) VALUES (?, ?, ?) RETURNING id",
                Long.class,
                sectionId,
                rowLabel,
                seatNumber
        );
    }

    private long insertGame(long homeTeamId, long awayTeamId, long stadiumId, String startsAt, String salesStartsAt) {
        return jdbc.queryForObject(
                """
                INSERT INTO games (home_team_id, away_team_id, stadium_id, starts_at, sales_starts_at)
                VALUES (?, ?, ?, ?::timestamptz, ?::timestamptz)
                RETURNING id
                """,
                Long.class,
                homeTeamId,
                awayTeamId,
                stadiumId,
                startsAt,
                salesStartsAt
        );
    }

    private void insertGameSectionPrice(long gameId, long stadiumId, long sectionId, int price) {
        jdbc.update(
                "INSERT INTO game_section_prices (game_id, stadium_id, section_id, price) VALUES (?, ?, ?, ?)",
                gameId,
                stadiumId,
                sectionId,
                price
        );
    }

    private long insertGameSeat(long gameId, long sectionId, long seatId) {
        return jdbc.queryForObject(
                "INSERT INTO game_seats (game_id, section_id, seat_id) VALUES (?, ?, ?) RETURNING id",
                Long.class,
                gameId,
                sectionId,
                seatId
        );
    }

    private long insertReservation(
            long userId,
            long gameId,
            long gameSeatId,
            int price,
            String status,
            String confirmedAt,
            String cancelledAt
    ) {
        return jdbc.queryForObject(
                """
                INSERT INTO reservations (
                    user_id, game_id, game_seat_id, price_snapshot, status,
                    held_at, hold_expires_at, confirmed_at, cancelled_at
                )
                VALUES (
                    ?, ?, ?, ?, ?,
                    '2026-11-13T00:00:00+09:00'::timestamptz,
                    '2026-11-13T00:05:00+09:00'::timestamptz,
                    ?::timestamptz,
                    ?::timestamptz
                )
                RETURNING id
                """,
                Long.class,
                userId,
                gameId,
                gameSeatId,
                price,
                status,
                confirmedAt,
                cancelledAt
        );
    }

    private long insertTestCard(long userId, String alias, String last4, LocalDate expiresOn, String brand) {
        return jdbc.queryForObject(
                """
                INSERT INTO test_cards (user_id, alias, number_last4, expires_on, brand)
                VALUES (?, ?, ?, ?, ?)
                RETURNING id
                """,
                Long.class,
                userId,
                alias,
                last4,
                expiresOn,
                brand
        );
    }

    private long insertPayment(
            long reservationId,
            long cardId,
            long userId,
            int amount,
            String status,
            String failureReason
    ) {
        return jdbc.queryForObject(
                """
                INSERT INTO payments (reservation_id, card_id, user_id, amount, status, failure_reason)
                VALUES (?, ?, ?, ?, ?, ?)
                RETURNING id
                """,
                Long.class,
                reservationId,
                cardId,
                userId,
                amount,
                status,
                failureReason
        );
    }

    private long insertRefund(long paymentId, long reservationId, String status, OffsetDateTime completedAt) {
        return jdbc.queryForObject(
                """
                INSERT INTO refunds (payment_id, reservation_id, status, completed_at)
                VALUES (?, ?, ?, ?)
                RETURNING id
                """,
                Long.class,
                paymentId,
                reservationId,
                status,
                completedAt
        );
    }

    private void insertIdempotencyKey(
            String key,
            long userId,
            long reservationId,
            String operationType,
            String requestHash,
            String processingStatus,
            String completedAt,
            String expiresAt
    ) {
        jdbc.update(
                """
                INSERT INTO idempotency_keys (
                    idempotency_key, user_id, reservation_id, operation_type,
                    request_hash, processing_status, completed_at, expires_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?::timestamptz, ?::timestamptz)
                """,
                key,
                userId,
                reservationId,
                operationType,
                requestHash,
                processingStatus,
                completedAt,
                expiresAt
        );
    }
}
