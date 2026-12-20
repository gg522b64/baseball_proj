package com.baseball.ticket.outbox;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "consumed_events")
public class ConsumedEvent implements Persistable<ConsumedEventId> {

    @EmbeddedId
    private ConsumedEventId id;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    @Transient
    private boolean isNew = true;

    protected ConsumedEvent() {
    }

    public ConsumedEvent(String consumerName, UUID eventId) {
        this(consumerName, eventId, Instant.now());
    }

    public ConsumedEvent(String consumerName, UUID eventId, Instant processedAt) {
        this.id = new ConsumedEventId(consumerName, eventId);
        this.processedAt = processedAt;
    }

    @Override
    public ConsumedEventId getId() {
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

    public Instant getProcessedAt() {
        return processedAt;
    }
}
