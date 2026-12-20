package com.baseball.ticket.outbox;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
@EnableKafka
@EnableConfigurationProperties(KafkaConsumerProperties.class)
public class KafkaConsumerConfig {

    /**
     * 처리 실패를 성공으로 바꾸지 않는다. 오프셋은 커밋하지 않고 1초 간격으로 재시도한다.
     * 격리 후보 오류는 설정된 횟수만큼 재시도한 뒤 PostgreSQL에 격리하고, 그 다음에만 승인한다.
     */
    @Bean
    CommonErrorHandler kafkaErrorHandler() {
        DefaultErrorHandler handler = new DefaultErrorHandler(new FixedBackOff(1_000L, FixedBackOff.UNLIMITED_ATTEMPTS));
        handler.setAckAfterHandle(false);
        return handler;
    }
}
