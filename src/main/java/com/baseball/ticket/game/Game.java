package com.baseball.ticket.game;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "games")
public class Game {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "home_team_id", nullable = false)
    private Long homeTeamId;

    @Column(name = "away_team_id", nullable = false)
    private Long awayTeamId;

    @Column(name = "stadium_id", nullable = false)
    private Long stadiumId;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "sales_starts_at", nullable = false)
    private Instant salesStartsAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Game() {
    }

    public Game(Long homeTeamId, Long awayTeamId, Long stadiumId, Instant startsAt, Instant salesStartsAt) {
        this.homeTeamId = homeTeamId;
        this.awayTeamId = awayTeamId;
        this.stadiumId = stadiumId;
        this.startsAt = startsAt;
        this.salesStartsAt = salesStartsAt;
        this.createdAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public Long getHomeTeamId() {
        return homeTeamId;
    }

    public Long getAwayTeamId() {
        return awayTeamId;
    }

    public Long getStadiumId() {
        return stadiumId;
    }

    public Instant getStartsAt() {
        return startsAt;
    }

    public Instant getSalesStartsAt() {
        return salesStartsAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
