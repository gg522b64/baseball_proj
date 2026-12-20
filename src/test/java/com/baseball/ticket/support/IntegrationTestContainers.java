package com.baseball.ticket.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import com.redis.testcontainers.RedisContainer;

/**
 * Shared container definitions for infrastructure smoke tests.
 * Requires a local Docker engine.
 */
public final class IntegrationTestContainers {

    public static final DockerImageName POSTGRES_IMAGE = DockerImageName.parse("postgres:16.11");
    public static final DockerImageName REDIS_IMAGE = DockerImageName.parse("redis:7.4.6");
    public static final DockerImageName KAFKA_IMAGE = DockerImageName.parse("apache/kafka:4.1.1");

    private IntegrationTestContainers() {
    }

    public static PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(POSTGRES_IMAGE)
                .withDatabaseName("ticket")
                .withUsername("ticket")
                .withPassword("ticket");
    }

    public static RedisContainer redis() {
        return new RedisContainer(REDIS_IMAGE);
    }

    public static KafkaContainer kafka() {
        return new KafkaContainer(KAFKA_IMAGE);
    }

    public static void register(
            DynamicPropertyRegistry registry,
            PostgreSQLContainer postgres,
            RedisContainer redis,
            KafkaContainer kafka
    ) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", postgres::getDriverClassName);
        registry.add("spring.data.redis.host", redis::getRedisHost);
        registry.add("spring.data.redis.port", redis::getRedisPort);
        registry.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("app.kafka.consumer-enabled", () -> "false");
    }
}
