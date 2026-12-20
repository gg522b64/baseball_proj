package com.baseball.ticket.outbox;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/kafka")
public class KafkaConsumerLagAdminController {

    private final KafkaConsumerLagService kafkaConsumerLagService;

    public KafkaConsumerLagAdminController(KafkaConsumerLagService kafkaConsumerLagService) {
        this.kafkaConsumerLagService = kafkaConsumerLagService;
    }

    @GetMapping("/consumer-lag")
    public List<KafkaConsumerLagService.ConsumerGroupLag> consumerLag() {
        return kafkaConsumerLagService.currentLag();
    }
}
