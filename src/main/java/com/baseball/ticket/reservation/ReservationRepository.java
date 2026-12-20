package com.baseball.ticket.reservation;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReservationRepository extends JpaRepository<Reservation, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Reservation r WHERE r.id = :id")
    Optional<Reservation> findByIdForUpdate(@Param("id") Long id);

    Optional<Reservation> findByUserIdAndGameIdAndStatusIn(
            Long userId,
            Long gameId,
            Collection<ReservationStatus> statuses
    );

    Optional<Reservation> findByGameSeatIdAndStatusIn(
            Long gameSeatId,
            Collection<ReservationStatus> statuses
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT r FROM Reservation r
            WHERE r.userId = :userId AND r.gameId = :gameId AND r.status IN :statuses
            """)
    Optional<Reservation> findByUserIdAndGameIdAndStatusInForUpdate(
            @Param("userId") Long userId,
            @Param("gameId") Long gameId,
            @Param("statuses") Collection<ReservationStatus> statuses
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT r FROM Reservation r
            WHERE r.gameSeatId = :gameSeatId AND r.status IN :statuses
            """)
    Optional<Reservation> findByGameSeatIdAndStatusInForUpdate(
            @Param("gameSeatId") Long gameSeatId,
            @Param("statuses") Collection<ReservationStatus> statuses
    );

    List<Reservation> findAllByStatusAndHoldExpiresAtBeforeOrderByHoldExpiresAtAscIdAsc(
            ReservationStatus status,
            Instant referenceTime,
            Pageable pageable
    );

    List<Reservation> findAllByUserIdOrderByCreatedAtDesc(Long userId);
}
