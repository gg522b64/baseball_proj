package com.baseball.ticket.game;

import java.io.Serializable;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

@Embeddable
public class GameSectionPriceId implements Serializable {

    @Column(name = "game_id", nullable = false)
    private Long gameId;

    @Column(name = "section_id", nullable = false)
    private Long sectionId;

    protected GameSectionPriceId() {
    }

    public GameSectionPriceId(Long gameId, Long sectionId) {
        this.gameId = gameId;
        this.sectionId = sectionId;
    }

    public Long getGameId() {
        return gameId;
    }

    public Long getSectionId() {
        return sectionId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof GameSectionPriceId that)) {
            return false;
        }
        return Objects.equals(gameId, that.gameId) && Objects.equals(sectionId, that.sectionId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(gameId, sectionId);
    }
}
