package com.baseball.ticket.outbox;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * DB 커밋이 끝난 뒤에만 오프셋을 승인한다.
 * 처리 실패 시 acknowledge하지 않으므로 같은 메시지가 다시 전달된다.
 * 격리된 실패 기록은 업무 처리 완료와 구분하며, 격리 커밋 후에만 승인한다.
 */
@Component
@ConditionalOnProperty(prefix = "app.kafka", name = "consumer-enabled", havingValue = "true", matchIfMissing = true)
public class TicketKafkaListeners {

    private static final Logger log = LoggerFactory.getLogger(TicketKafkaListeners.class);

    private final KafkaConsumerDispatchService dispatchService;

    public TicketKafkaListeners(KafkaConsumerDispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    @KafkaListener(
            id = "reservation-confirmed-listener",
            topics = "${app.outbox.reservation-confirmed-topic}",
            groupId = "ticket-reservation-confirmed",
            ackMode = "MANUAL_IMMEDIATE"
    )
    public void onReservationConfirmed(ConsumerRecord<String, String> record, Acknowledgment acknowledgment) {
        try {
            dispatchService.consumeReservationConfirmed(
                    record.topic(),
                    record.partition(),
                    record.offset(),
                    record.value()
            );
            acknowledgment.acknowledge();
        } catch (RuntimeException ex) {
            log.error(
                    "Reservation consumer failed. topic={} partition={} offset={} payload will be retried without offset commit",
                    record.topic(),
                    record.partition(),
                    record.offset(),
                    ex
            );
            throw ex;
        }
    }

    @KafkaListener(
            id = "refund-requested-listener",
            topics = "${app.outbox.refund-requested-topic}",
            groupId = "ticket-refund-requested",
            ackMode = "MANUAL_IMMEDIATE"
    )
    public void onRefundRequested(ConsumerRecord<String, String> record, Acknowledgment acknowledgment) {
        try {
            dispatchService.consumeRefundRequested(
                    record.topic(),
                    record.partition(),
                    record.offset(),
                    record.value()
            );
            acknowledgment.acknowledge();
        } catch (RuntimeException ex) {
            log.error(
                    "Refund consumer failed. topic={} partition={} offset={} payload will be retried without offset commit",
                    record.topic(),
                    record.partition(),
                    record.offset(),
                    ex
            );
            throw ex;
        }
    }
}
