package com.baseball.ticket.game;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "game_seats")
public class GameSeat {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "game_id", nullable = false)
    private Long gameId;

    @Column(name = "section_id", nullable = false)
    private Long sectionId;

    @Column(name = "seat_id", nullable = false)
    private Long seatId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private GameSeatStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected GameSeat() {
    }

    public GameSeat(Long gameId, Long sectionId, Long seatId) {
        this.gameId = gameId;
        this.sectionId = sectionId;
        this.seatId = seatId;
        this.status = GameSeatStatus.AVAILABLE;
        this.createdAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public Long getGameId() {
        return gameId;
    }

    public Long getSectionId() {
        return sectionId;
    }

    public Long getSeatId() {
        return seatId;
    }

    public GameSeatStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void updateStatus(GameSeatStatus status) {
        this.status = status;
    }

    public void hold() {
        this.status = GameSeatStatus.HELD;
    }

    public void release() {
        this.status = GameSeatStatus.AVAILABLE;
    }

    public void sell() {
        this.status = GameSeatStatus.SOLD;
    }
}
