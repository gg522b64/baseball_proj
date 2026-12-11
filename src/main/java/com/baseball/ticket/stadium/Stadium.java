package com.baseball.ticket.stadium;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "stadiums")
public class Stadium {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "city", nullable = false, length = 100)
    private String city;

    @Column(name = "reference_capacity")
    private Integer referenceCapacity;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Stadium() {
    }

    public Stadium(String name, String city, Integer referenceCapacity) {
        this.name = name;
        this.city = city;
        this.referenceCapacity = referenceCapacity;
        this.createdAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getCity() {
        return city;
    }

    public Integer getReferenceCapacity() {
        return referenceCapacity;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
