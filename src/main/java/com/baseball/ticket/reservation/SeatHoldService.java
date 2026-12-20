package com.baseball.ticket.reservation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import jakarta.persistence.EntityManager;

import com.baseball.ticket.common.exception.BusinessException;
import com.baseball.ticket.common.exception.ErrorCode;
import com.baseball.ticket.common.time.DatabaseClock;
import com.baseball.ticket.game.Game;
import com.baseball.ticket.game.GameRepository;
import com.baseball.ticket.game.GameSeat;
import com.baseball.ticket.game.GameSeatRepository;
import com.baseball.ticket.game.GameSeatStatus;
import com.baseball.ticket.game.GameSectionPrice;
import com.baseball.ticket.game.GameSectionPriceId;
import com.baseball.ticket.game.GameSectionPriceRepository;
import com.baseball.ticket.game.GameTimePolicy;
import com.baseball.ticket.reservation.dto.HoldResponse;
import com.baseball.ticket.user.UserRepository;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SeatHoldService {

    static final List<ReservationStatus> ACTIVE_STATUSES = List.of(
            ReservationStatus.HELD,
            ReservationStatus.CONFIRMED
    );

    private final UserRepository userRepository;
    private final GameRepository gameRepository;
    private final GameSeatRepository gameSeatRepository;
    private final GameSectionPriceRepository gameSectionPriceRepository;
    private final ReservationRepository reservationRepository;
    private final DatabaseClock databaseClock;
    private final SeatHoldProbe probe;
    private final EntityManager entityManager;

    public SeatHoldService(
            UserRepository userRepository,
            GameRepository gameRepository,
            GameSeatRepository gameSeatRepository,
            GameSectionPriceRepository gameSectionPriceRepository,
            ReservationRepository reservationRepository,
            DatabaseClock databaseClock,
            SeatHoldProbe probe,
            EntityManager entityManager
    ) {
        this.userRepository = userRepository;
        this.gameRepository = gameRepository;
        this.gameSeatRepository = gameSeatRepository;
        this.gameSectionPriceRepository = gameSectionPriceRepository;
        this.reservationRepository = reservationRepository;
        this.databaseClock = databaseClock;
        this.probe = probe;
        this.entityManager = entityManager;
    }

    /**
     * 잠금 순서: 요청 사용자 → game_seats ID 오름차순 → reservations ID 오름차순 → clock_timestamp().
     * 경기장 행은 잠그지 않아 서로 다른 좌석 선점이 직렬화되지 않게 한다.
     */
    @Transactional
    public HoldResponse hold(Long userId, Long gameId, Long seatId) {
        userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
        Game game = gameRepository.findById(gameId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "경기를 찾을 수 없습니다."));
        GameSeat targetSeat = gameSeatRepository.findByGameIdAndSeatId(gameId, seatId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SEAT_NOT_ON_SALE));

        Optional<Reservation> discoveredUserActive = reservationRepository.findByUserIdAndGameIdAndStatusIn(
                userId, gameId, ACTIVE_STATUSES);
        Optional<Reservation> discoveredSeatActive = reservationRepository.findByGameSeatIdAndStatusIn(
                targetSeat.getId(), ACTIVE_STATUSES);

        lockGameSeats(targetSeat.getId(), discoveredUserActive);
        Optional<Reservation> userActive = reservationRepository.findByUserIdAndGameIdAndStatusInForUpdate(
                userId, gameId, ACTIVE_STATUSES);
        Optional<Reservation> seatActive = reservationRepository.findByGameSeatIdAndStatusInForUpdate(
                targetSeat.getId(), ACTIVE_STATUSES);
        lockReservations(userActive, seatActive, discoveredUserActive, discoveredSeatActive);

        Instant validatedAt = databaseClock.now();
        expireIfNeeded(userActive, validatedAt);
        expireIfNeeded(seatActive, validatedAt);

        GameSeat lockedTarget = lockAndRefreshSeat(targetSeat.getId());

        if (!GameTimePolicy.isHoldWindowOpen(validatedAt, game.getSalesStartsAt(), game.getStartsAt())) {
            throw new BusinessException(ErrorCode.HOLD_WINDOW_CLOSED);
        }

        Optional<Reservation> currentUserActive = reservationRepository.findByUserIdAndGameIdAndStatusIn(
                userId, gameId, ACTIVE_STATUSES);
        if (currentUserActive.isPresent()) {
            if (currentUserActive.get().getStatus() == ReservationStatus.CONFIRMED) {
                throw new BusinessException(ErrorCode.CONFIRMED_RESERVATION_EXISTS);
            }
            throw new BusinessException(ErrorCode.ACTIVE_HOLD_EXISTS);
        }
        if (lockedTarget.getStatus() != GameSeatStatus.AVAILABLE) {
            throw new BusinessException(ErrorCode.SEAT_NOT_AVAILABLE);
        }

        GameSectionPrice price = gameSectionPriceRepository
                .findById(new GameSectionPriceId(gameId, lockedTarget.getSectionId()))
                .orElseThrow(() -> new BusinessException(ErrorCode.SEAT_NOT_ON_SALE));

        try {
            Reservation reservation = reservationRepository.saveAndFlush(new Reservation(
                    userId,
                    gameId,
                    lockedTarget.getId(),
                    price.getPrice(),
                    validatedAt,
                    GameTimePolicy.holdExpiresAt(validatedAt)
            ));
            lockedTarget.hold();
            gameSeatRepository.saveAndFlush(lockedTarget);
            probe.afterWrites();
            return new HoldResponse(
                    reservation.getId(),
                    gameId,
                    seatId,
                    lockedTarget.getId(),
                    reservation.getStatus(),
                    reservation.getPriceSnapshot(),
                    reservation.getHeldAt(),
                    reservation.getHoldExpiresAt()
            );
        } catch (DataIntegrityViolationException ex) {
            if (causedBy(ex, "uq_reservations_active_user_game")) {
                throw new BusinessException(ErrorCode.ACTIVE_HOLD_EXISTS);
            }
            throw new BusinessException(ErrorCode.SEAT_NOT_AVAILABLE);
        }
    }

    private void lockGameSeats(Long targetSeatId, Optional<Reservation> userActive) {
        Set<Long> seatIds = new LinkedHashSet<>();
        seatIds.add(targetSeatId);
        userActive.ifPresent(reservation -> seatIds.add(reservation.getGameSeatId()));
        List<Long> ordered = new ArrayList<>(seatIds);
        ordered.sort(Comparator.naturalOrder());
        for (Long gameSeatId : ordered) {
            lockAndRefreshSeat(gameSeatId);
        }
    }

    private void lockReservations(
            Optional<Reservation> userActive,
            Optional<Reservation> seatActive,
            Optional<Reservation> discoveredUserActive,
            Optional<Reservation> discoveredSeatActive
    ) {
        Set<Long> reservationIds = new LinkedHashSet<>();
        userActive.ifPresent(reservation -> reservationIds.add(reservation.getId()));
        seatActive.ifPresent(reservation -> reservationIds.add(reservation.getId()));
        discoveredUserActive.ifPresent(reservation -> reservationIds.add(reservation.getId()));
        discoveredSeatActive.ifPresent(reservation -> reservationIds.add(reservation.getId()));
        List<Long> ordered = new ArrayList<>(reservationIds);
        ordered.sort(Comparator.naturalOrder());
        for (Long reservationId : ordered) {
            reservationRepository.findByIdForUpdate(reservationId).ifPresent(this::refresh);
        }
    }

    private GameSeat lockAndRefreshSeat(Long gameSeatId) {
        GameSeat seat = gameSeatRepository.findByIdForUpdate(gameSeatId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SEAT_NOT_ON_SALE));
        refresh(seat);
        return seat;
    }

    private void refresh(Object entity) {
        entityManager.refresh(entity);
    }

    private void expireIfNeeded(Optional<Reservation> reservation, Instant validatedAt) {
        if (reservation.isEmpty()) {
            return;
        }
        Reservation locked = reservationRepository.findByIdForUpdate(reservation.get().getId()).orElse(null);
        if (locked == null) {
            return;
        }
        refresh(locked);
        if (locked.getStatus() != ReservationStatus.HELD) {
            return;
        }
        if (!GameTimePolicy.isHoldExpired(validatedAt, locked.getHoldExpiresAt())) {
            return;
        }
        GameSeat seat = lockAndRefreshSeat(locked.getGameSeatId());
        locked.expire();
        if (seat.getStatus() == GameSeatStatus.HELD) {
            seat.release();
        }
        reservationRepository.saveAndFlush(locked);
        gameSeatRepository.saveAndFlush(seat);
    }

    private boolean causedBy(Throwable error, String token) {
        Throwable current = error;
        while (current != null) {
            if (current.getMessage() != null && current.getMessage().contains(token)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
