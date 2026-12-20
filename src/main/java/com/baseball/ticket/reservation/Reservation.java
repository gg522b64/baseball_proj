package com.baseball.ticket.reservation;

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
@Table(name = "reservations")
public class Reservation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "game_id", nullable = false)
    private Long gameId;

    @Column(name = "game_seat_id", nullable = false)
    private Long gameSeatId;

    @Column(name = "price_snapshot", nullable = false)
    private Integer priceSnapshot;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ReservationStatus status;

    @Column(name = "held_at", nullable = false)
    private Instant heldAt;

    @Column(name = "hold_expires_at", nullable = false)
    private Instant holdExpiresAt;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Reservation() {
    }

    public Reservation(
            Long userId,
            Long gameId,
            Long gameSeatId,
            Integer priceSnapshot,
            Instant heldAt,
            Instant holdExpiresAt
    ) {
        this.userId = userId;
        this.gameId = gameId;
        this.gameSeatId = gameSeatId;
        this.priceSnapshot = priceSnapshot;
        this.status = ReservationStatus.HELD;
        this.heldAt = heldAt;
        this.holdExpiresAt = holdExpiresAt;
        this.createdAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public Long getUserId() {
        return userId;
    }

    public Long getGameId() {
        return gameId;
    }

    public Long getGameSeatId() {
        return gameSeatId;
    }

    public Integer getPriceSnapshot() {
        return priceSnapshot;
    }

    public ReservationStatus getStatus() {
        return status;
    }

    public Instant getHeldAt() {
        return heldAt;
    }

    public Instant getHoldExpiresAt() {
        return holdExpiresAt;
    }

    public Instant getConfirmedAt() {
        return confirmedAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void expire() {
        if (this.status != ReservationStatus.HELD) {
            throw new IllegalStateException("Only HELD reservations can expire");
        }
        this.status = ReservationStatus.EXPIRED;
    }

    public void confirm(Instant confirmedAt) {
        if (this.status != ReservationStatus.HELD) {
            throw new IllegalStateException("Only HELD reservations can be confirmed");
        }
        this.status = ReservationStatus.CONFIRMED;
        this.confirmedAt = confirmedAt;
    }

    public void failPayment() {
        if (this.status != ReservationStatus.HELD) {
            throw new IllegalStateException("Only HELD reservations can fail payment");
        }
        this.status = ReservationStatus.PAYMENT_FAILED;
    }

    public void cancel(Instant cancelledAt) {
        if (this.status != ReservationStatus.CONFIRMED) {
            throw new IllegalStateException("Only CONFIRMED reservations can be cancelled");
        }
        this.status = ReservationStatus.CANCELLED;
        this.cancelledAt = cancelledAt;
    }
}
