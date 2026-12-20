package com.baseball.ticket.outbox;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.stereotype.Service;

@Service
public class KafkaConsumerLagService {

    private final KafkaAdmin kafkaAdmin;
    private final String reservationConfirmedTopic;
    private final String refundRequestedTopic;

    public KafkaConsumerLagService(
            KafkaAdmin kafkaAdmin,
            @Value("${app.outbox.reservation-confirmed-topic}") String reservationConfirmedTopic,
            @Value("${app.outbox.refund-requested-topic}") String refundRequestedTopic
    ) {
        this.kafkaAdmin = kafkaAdmin;
        this.reservationConfirmedTopic = reservationConfirmedTopic;
        this.refundRequestedTopic = refundRequestedTopic;
    }

    public List<ConsumerGroupLag> currentLag() {
        try (AdminClient admin = AdminClient.create(kafkaAdmin.getConfigurationProperties())) {
            List<ConsumerGroupLag> result = new ArrayList<>();
            result.addAll(lagOf(admin, "ticket-reservation-confirmed", reservationConfirmedTopic));
            result.addAll(lagOf(admin, "ticket-refund-requested", refundRequestedTopic));
            return result;
        } catch (Exception ex) {
            throw new IllegalStateException("Kafka consumer lag를 조회하지 못했습니다.", ex);
        }
    }

    private List<ConsumerGroupLag> lagOf(AdminClient admin, String groupId, String topic) throws Exception {
        Map<TopicPartition, OffsetAndMetadata> committed = admin.listConsumerGroupOffsets(groupId)
                .partitionsToOffsetAndMetadata()
                .get(10, TimeUnit.SECONDS);
        List<ConsumerGroupLag> lags = new ArrayList<>();
        for (Map.Entry<TopicPartition, OffsetAndMetadata> entry : committed.entrySet()) {
            TopicPartition topicPartition = entry.getKey();
            if (!topic.equals(topicPartition.topic())) {
                continue;
            }
            long end = admin.listOffsets(Map.of(topicPartition, OffsetSpec.latest()))
                    .partitionResult(topicPartition)
                    .get(10, TimeUnit.SECONDS)
                    .offset();
            long committedOffset = entry.getValue() == null ? 0L : entry.getValue().offset();
            lags.add(new ConsumerGroupLag(
                    groupId,
                    topicPartition.topic(),
                    topicPartition.partition(),
                    committedOffset,
                    end,
                    Math.max(0L, end - committedOffset)
            ));
        }
        return lags;
    }

    public record ConsumerGroupLag(
            String groupId,
            String topic,
            int partition,
            long committedOffset,
            long endOffset,
            long lag
    ) {
    }
}
