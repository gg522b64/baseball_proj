package com.baseball.ticket.outbox;

import com.baseball.ticket.common.time.DatabaseClock;
import com.baseball.ticket.notification.Notification;
import com.baseball.ticket.notification.NotificationRepository;
import com.baseball.ticket.reservation.Reservation;
import com.baseball.ticket.reservation.ReservationRepository;
import com.baseball.ticket.reservation.ReservationStatus;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReservationConfirmedConsumerService {

    public static final String CONSUMER_NAME = "reservation-confirmed-consumer";
    public static final String EVENT_TYPE = "RESERVATION_CONFIRMED";

    private static final Logger log = LoggerFactory.getLogger(ReservationConfirmedConsumerService.class);

    private final ConsumedEventRepository consumedEventRepository;
    private final ReservationRepository reservationRepository;
    private final NotificationRepository notificationRepository;
    private final DatabaseClock databaseClock;
    private final KafkaConsumerProbe probe;

    public ReservationConfirmedConsumerService(
            ConsumedEventRepository consumedEventRepository,
            ReservationRepository reservationRepository,
            NotificationRepository notificationRepository,
            DatabaseClock databaseClock,
            KafkaConsumerProbe probe
    ) {
        this.consumedEventRepository = consumedEventRepository;
        this.reservationRepository = reservationRepository;
        this.notificationRepository = notificationRepository;
        this.databaseClock = databaseClock;
        this.probe = probe;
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
            log.info("Skip duplicate reservation-confirmed event. eventId={}", envelope.eventId());
            return;
        }

        long reservationId = envelope.requiredLong("reservationId");
        long userId = envelope.requiredLong("userId");
        if (reservationId != envelope.aggregateId()) {
            throw KafkaEventProcessingException.isolationCandidate(
                    KafkaConsumerErrorType.INVALID_PAYLOAD,
                    "reservationId does not match aggregateId"
            );
        }

        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new KafkaEventProcessingException("Reservation not found: " + reservationId));
        if (!reservation.getUserId().equals(userId)) {
            throw new KafkaEventProcessingException("Reservation owner does not match event userId");
        }
        if (reservation.getStatus() != ReservationStatus.CONFIRMED
                && reservation.getStatus() != ReservationStatus.CANCELLED) {
            throw new KafkaEventProcessingException("Reservation is not confirmed: " + reservationId);
        }

        notificationRepository.saveAndFlush(new Notification(
                userId,
                envelope.eventId(),
                "예매가 확정되었습니다. 예약번호 " + reservationId,
                databaseClock.now()
        ));
        probe.afterBusiness();
    }
}
