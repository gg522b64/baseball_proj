package com.baseball.ticket.game;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface GameSeatRepository extends JpaRepository<GameSeat, Long> {

    Optional<GameSeat> findByGameIdAndSeatId(Long gameId, Long seatId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT gs FROM GameSeat gs WHERE gs.gameId = :gameId AND gs.seatId = :seatId")
    Optional<GameSeat> findByGameIdAndSeatIdForUpdate(@Param("gameId") Long gameId, @Param("seatId") Long seatId);

    List<GameSeat> findAllByGameIdAndSectionId(Long gameId, Long sectionId);

    long countByGameId(Long gameId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT gs FROM GameSeat gs WHERE gs.id = :id")
    Optional<GameSeat> findByIdForUpdate(@Param("id") Long id);
}
