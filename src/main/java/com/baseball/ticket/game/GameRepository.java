package com.baseball.ticket.game;

import java.time.Instant;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface GameRepository extends JpaRepository<Game, Long> {

    boolean existsByHomeTeamIdAndStartsAtAfter(Long homeTeamId, Instant referenceTime);

    boolean existsByStadiumIdAndStartsAt(Long stadiumId, Instant startsAt);

    List<Game> findAllByStadiumIdAndSalesStartsAtAfter(Long stadiumId, Instant validatedAt);

    List<Game> findAllByOrderByStartsAtAscIdAsc();
}
