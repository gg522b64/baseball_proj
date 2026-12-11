package com.baseball.ticket.payment;

import java.time.Instant;
import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "test_cards")
public class TestCard {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "alias", nullable = false, length = 100)
    private String alias;

    @Column(name = "number_last4", nullable = false, length = 4)
    private String numberLast4;

    @Column(name = "expires_on", nullable = false)
    private LocalDate expiresOn;

    @Enumerated(EnumType.STRING)
    @Column(name = "brand", nullable = false, length = 20)
    private CardBrand brand;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected TestCard() {
    }

    public TestCard(Long userId, String alias, String numberLast4, LocalDate expiresOn, CardBrand brand) {
        this.userId = userId;
        this.alias = alias;
        this.numberLast4 = numberLast4;
        this.expiresOn = expiresOn;
        this.brand = brand;
        this.createdAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public Long getUserId() {
        return userId;
    }

    public String getAlias() {
        return alias;
    }

    public String getNumberLast4() {
        return numberLast4;
    }

    public LocalDate getExpiresOn() {
        return expiresOn;
    }

    public CardBrand getBrand() {
        return brand;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
