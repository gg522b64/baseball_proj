package com.baseball.ticket.outbox;

import jakarta.persistence.EntityManager;

import com.baseball.ticket.common.time.DatabaseClock;
import com.baseball.ticket.payment.Payment;
import com.baseball.ticket.payment.PaymentRepository;
import com.baseball.ticket.payment.PaymentStatus;
import com.baseball.ticket.refund.Refund;
import com.baseball.ticket.refund.RefundRepository;
import com.baseball.ticket.refund.RefundStatus;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RefundRequestedConsumerService {

    public static final String CONSUMER_NAME = "refund-requested-consumer";
    public static final String EVENT_TYPE = "REFUND_REQUESTED";

    private static final Logger log = LoggerFactory.getLogger(RefundRequestedConsumerService.class);

    private final ConsumedEventRepository consumedEventRepository;
    private final RefundRepository refundRepository;
    private final PaymentRepository paymentRepository;
    private final DatabaseClock databaseClock;
    private final KafkaConsumerProbe probe;
    private final EntityManager entityManager;

    public RefundRequestedConsumerService(
            ConsumedEventRepository consumedEventRepository,
            RefundRepository refundRepository,
            PaymentRepository paymentRepository,
            DatabaseClock databaseClock,
            KafkaConsumerProbe probe,
            EntityManager entityManager
    ) {
        this.consumedEventRepository = consumedEventRepository;
        this.refundRepository = refundRepository;
        this.paymentRepository = paymentRepository;
        this.databaseClock = databaseClock;
        this.probe = probe;
        this.entityManager = entityManager;
    }

    @Transactional
    public void consume(String rawEvent) {
        KafkaEventEnvelope envelope = KafkaEventEnvelope.parse(rawEvent);
        envelope.requireSupported(EVENT_TYPE);

        int claimed = consumedEventRepository.insertIfAbsent(
                CONSUMER_NAME,
                envelope.eventId(),
                databaseClock.now()
        );
        if (claimed == 0) {
            log.info("Skip duplicate refund-requested event. eventId={}", envelope.eventId());
            return;
        }

        long reservationId = envelope.requiredLong("reservationId");
        long paymentId = envelope.requiredLong("paymentId");
        long refundId = envelope.requiredLong("refundId");
        int amount = envelope.requiredInt("amount");
        if (reservationId != envelope.aggregateId()) {
            throw KafkaEventProcessingException.isolationCandidate(
                    KafkaConsumerErrorType.INVALID_PAYLOAD,
                    "reservationId does not match aggregateId"
            );
        }

        Refund refund = refundRepository.findByIdForUpdate(refundId)
                .orElseThrow(() -> new KafkaEventProcessingException("Refund not found: " + refundId));
        entityManager.refresh(refund);
        if (!refund.getReservationId().equals(reservationId) || !refund.getPaymentId().equals(paymentId)) {
            throw new KafkaEventProcessingException("Refund identifiers do not match event payload");
        }

        Payment payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new KafkaEventProcessingException("Payment not found: " + paymentId));
        if (payment.getStatus() != PaymentStatus.SUCCEEDED
                || !payment.getReservationId().equals(reservationId)
                || payment.getAmount() != amount) {
            throw new KafkaEventProcessingException("Payment does not match refund event payload");
        }

        if (refund.getStatus() == RefundStatus.REQUESTED) {
            refund.complete(databaseClock.now());
            refundRepository.saveAndFlush(refund);
        } else if (refund.getStatus() != RefundStatus.COMPLETED) {
            throw new KafkaEventProcessingException("Refund is not completable: " + refundId);
        }
        probe.afterBusiness();
    }
}
