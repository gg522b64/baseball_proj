package com.baseball.ticket.game;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface GameSectionPriceRepository extends JpaRepository<GameSectionPrice, GameSectionPriceId> {

    List<GameSectionPrice> findAllByIdGameId(Long gameId);

    List<GameSectionPrice> findAllByIdSectionId(Long sectionId);
}
