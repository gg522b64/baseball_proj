package com.baseball.ticket.common.time;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Date;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Component;

/**
 * 업무 시각은 애플리케이션 시계가 아니라 PostgreSQL {@code clock_timestamp()}를 사용한다.
 */
@Component
public class DatabaseClock {

    private final EntityManager entityManager;

    public DatabaseClock(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public Instant now() {
        Object value = entityManager.createNativeQuery("SELECT clock_timestamp()").getSingleResult();
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof OffsetDateTime offsetDateTime) {
            return offsetDateTime.toInstant();
        }
        if (value instanceof Date date) {
            return date.toInstant();
        }
        throw new IllegalStateException("Unsupported clock_timestamp() type: " + value.getClass().getName());
    }
}
