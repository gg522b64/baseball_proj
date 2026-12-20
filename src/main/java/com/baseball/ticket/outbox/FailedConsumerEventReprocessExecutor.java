package com.baseball.ticket.outbox;

import java.time.Instant;

import com.baseball.ticket.common.exception.BusinessException;
import com.baseball.ticket.common.exception.ErrorCode;
import com.baseball.ticket.common.time.DatabaseClock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FailedConsumerEventReprocessExecutor {

    private static final Logger log = LoggerFactory.getLogger(FailedConsumerEventReprocessExecutor.class);

    private final FailedConsumerEventRepository failedConsumerEventRepository;
    private final ReservationConfirmedConsumerService reservationConfirmedConsumerService;
    private final RefundRequestedConsumerService refundRequestedConsumerService;
    private final DatabaseClock databaseClock;

    public FailedConsumerEventReprocessExecutor(
            FailedConsumerEventRepository failedConsumerEventRepository,
            ReservationConfirmedConsumerService reservationConfirmedConsumerService,
            RefundRequestedConsumerService refundRequestedConsumerService,
            DatabaseClock databaseClock
    ) {
        this.failedConsumerEventRepository = failedConsumerEventRepository;
        this.reservationConfirmedConsumerService = reservationConfirmedConsumerService;
        this.refundRequestedConsumerService = refundRequestedConsumerService;
        this.databaseClock = databaseClock;
    }

    @Transactional
    public FailedConsumerEvent replacePayload(long id, String payload) {
        FailedConsumerEvent event = lockedIsolated(id);
        if (event.getReprocessStatus() == FailedConsumerReprocessStatus.SUCCEEDED) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, "이미 재처리에 성공한 이벤트입니다.");
        }
        if (payload == null) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, "재처리 payload가 필요합니다.");
        }
        event.replacePayload(payload, databaseClock.now());
        return failedConsumerEventRepository.saveAndFlush(event);
    }

    @Transactional
    public FailedConsumerEvent reprocessInTransaction(long id) {
        FailedConsumerEvent event = lockedIsolated(id);
        if (event.getReprocessStatus() == FailedConsumerReprocessStatus.SUCCEEDED) {
            return event;
        }

        consumeByName(event.getConsumerName(), event.getPayload());

        Instant now = databaseClock.now();
        event.markReprocessSucceeded(now);
        FailedConsumerEvent saved = failedConsumerEventRepository.saveAndFlush(event);
        log.info(
                "Reprocessed isolated consumer event. id={} topic={} partition={} offset={} consumer={} eventId={}",
                saved.getId(),
                saved.getTopic(),
                saved.getPartitionId(),
                saved.getRecordOffset(),
                saved.getConsumerName(),
                saved.getEventId()
        );
        return saved;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markFailed(long id, RuntimeException error) {
        failedConsumerEventRepository.findByIdForUpdate(id).ifPresent(event -> {
            if (event.getStatus() != FailedConsumerEventStatus.ISOLATED) {
                return;
            }
            if (event.getReprocessStatus() == FailedConsumerReprocessStatus.SUCCEEDED) {
                return;
            }
            Instant now = databaseClock.now();
            event.markReprocessFailed(FailedConsumerEventIsolationService.sanitizeReason(error.getMessage()), now);
            failedConsumerEventRepository.saveAndFlush(event);
            log.warn(
                    "Reprocess failed. id={} topic={} partition={} offset={} consumer={} errorType={}",
                    event.getId(),
                    event.getTopic(),
                    event.getPartitionId(),
                    event.getRecordOffset(),
                    event.getConsumerName(),
                    error.getClass().getSimpleName()
            );
        });
    }

    private FailedConsumerEvent lockedIsolated(long id) {
        FailedConsumerEvent event = failedConsumerEventRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "실패 이벤트를 찾을 수 없습니다."));
        if (event.getStatus() != FailedConsumerEventStatus.ISOLATED) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, "격리된 실패 이벤트만 재처리할 수 있습니다.");
        }
        return event;
    }

    private void consumeByName(String consumerName, String payload) {
        if (ReservationConfirmedConsumerService.CONSUMER_NAME.equals(consumerName)) {
            reservationConfirmedConsumerService.consume(payload);
            return;
        }
        if (RefundRequestedConsumerService.CONSUMER_NAME.equals(consumerName)) {
            refundRequestedConsumerService.consume(payload);
            return;
        }
        throw new BusinessException(ErrorCode.INVALID_REQUEST, "지원하지 않는 Consumer입니다.");
    }
}
