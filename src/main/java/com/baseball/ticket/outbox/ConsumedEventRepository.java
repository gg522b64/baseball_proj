package com.baseball.ticket.outbox;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ConsumedEventRepository extends JpaRepository<ConsumedEvent, ConsumedEventId> {

    boolean existsByIdConsumerNameAndIdEventId(String consumerName, UUID eventId);
}
