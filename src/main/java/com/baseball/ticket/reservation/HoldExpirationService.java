package com.baseball.ticket.reservation;

import java.time.Instant;
import java.util.List;

import jakarta.persistence.EntityManager;

import com.baseball.ticket.common.time.DatabaseClock;
import com.baseball.ticket.game.GameSeat;
import com.baseball.ticket.game.GameSeatRepository;
import com.baseball.ticket.game.GameSeatStatus;
import com.baseball.ticket.game.GameTimePolicy;

import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class HoldExpirationService {

    static final int BATCH_SIZE = 100;

    private final ReservationRepository reservationRepository;
    private final GameSeatRepository gameSeatRepository;
    private final DatabaseClock databaseClock;
    private final JdbcTemplate jdbcTemplate;
    private final EntityManager entityManager;
    private final HoldExpirationService self;

    public HoldExpirationService(
            ReservationRepository reservationRepository,
            GameSeatRepository gameSeatRepository,
            DatabaseClock databaseClock,
            JdbcTemplate jdbcTemplate,
            EntityManager entityManager,
            @Lazy HoldExpirationService self
    ) {
        this.reservationRepository = reservationRepository;
        this.gameSeatRepository = gameSeatRepository;
        this.databaseClock = databaseClock;
        this.jdbcTemplate = jdbcTemplate;
        this.entityManager = entityManager;
        this.self = self;
    }

    public int expireDueHolds() {
        int expired = 0;
        for (Long reservationId : self.findDueHoldIds()) {
            if (self.expireOne(reservationId)) {
                expired++;
            }
        }
        return expired;
    }

    @Transactional(readOnly = true)
    public List<Long> findDueHoldIds() {
        Instant scanAt = jdbcTemplate.queryForObject(
                "SELECT clock_timestamp()",
                (rs, rowNum) -> rs.getTimestamp(1).toInstant()
        );
        return reservationRepository.findAllByStatusAndHoldExpiresAtBeforeOrderByHoldExpiresAtAscIdAsc(
                ReservationStatus.HELD,
                scanAt,
                PageRequest.of(0, BATCH_SIZE)
        ).stream().map(Reservation::getId).toList();
    }

    /**
     * Scheduler와 Lazy 정리가 같은 순서로 잠근다. game_seats 다음 reservations.
     * 사용자 행은 잠그지 않는다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean expireOne(Long reservationId) {
        Reservation preview = reservationRepository.findById(reservationId).orElse(null);
        if (preview == null || preview.getStatus() != ReservationStatus.HELD) {
            return false;
        }
        GameSeat seat = gameSeatRepository.findByIdForUpdate(preview.getGameSeatId()).orElse(null);
        Reservation reservation = reservationRepository.findByIdForUpdate(reservationId).orElse(null);
        if (seat == null || reservation == null) {
            return false;
        }
        entityManager.refresh(seat);
        entityManager.refresh(reservation);
        if (reservation.getStatus() != ReservationStatus.HELD) {
            return false;
        }
        Instant validatedAt = databaseClock.now();
        if (!GameTimePolicy.isHoldExpired(validatedAt, reservation.getHoldExpiresAt())) {
            return false;
        }
        reservation.expire();
        if (seat.getStatus() == GameSeatStatus.HELD) {
            seat.release();
        }
        reservationRepository.saveAndFlush(reservation);
        gameSeatRepository.saveAndFlush(seat);
        return true;
    }
}
