package com.baseball.ticket.team;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "teams")
public class Team {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "home_stadium_id")
    private Long homeStadiumId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Team() {
    }

    public Team(String name, Long homeStadiumId) {
        this.name = name;
        this.homeStadiumId = homeStadiumId;
        this.createdAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public Long getHomeStadiumId() {
        return homeStadiumId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void changeHomeStadium(Long homeStadiumId) {
        this.homeStadiumId = homeStadiumId;
    }
}
