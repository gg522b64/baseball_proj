package com.baseball.ticket.game;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "game_section_prices")
public class GameSectionPrice implements Persistable<GameSectionPriceId> {

    @EmbeddedId
    private GameSectionPriceId id;

    @Column(name = "stadium_id", nullable = false)
    private Long stadiumId;

    @Column(name = "price", nullable = false)
    private Integer price;

    @Transient
    private boolean isNew = true;

    protected GameSectionPrice() {
    }

    public GameSectionPrice(Long gameId, Long stadiumId, Long sectionId, Integer price) {
        this.id = new GameSectionPriceId(gameId, sectionId);
        this.stadiumId = stadiumId;
        this.price = price;
    }

    @Override
    public GameSectionPriceId getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }

    public Long getStadiumId() {
        return stadiumId;
    }

    public Integer getPrice() {
        return price;
    }
}
