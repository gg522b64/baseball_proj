package com.baseball.ticket.payment;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import com.baseball.ticket.common.exception.BusinessException;
import com.baseball.ticket.common.exception.ErrorCode;
import com.baseball.ticket.common.time.DatabaseClock;
import com.baseball.ticket.game.GameSeat;
import com.baseball.ticket.game.GameSeatRepository;
import com.baseball.ticket.game.GameSeatStatus;
import com.baseball.ticket.game.GameTimePolicy;
import com.baseball.ticket.outbox.OutboxEvent;
import com.baseball.ticket.outbox.OutboxEventRepository;
import com.baseball.ticket.payment.dto.PaymentResponse;
import com.baseball.ticket.reservation.Reservation;
import com.baseball.ticket.reservation.ReservationRepository;
import com.baseball.ticket.reservation.ReservationStatus;
import com.baseball.ticket.user.UserRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentService {

    static final String OUTBOX_EVENT_TYPE = "RESERVATION_CONFIRMED";
    static final String OUTBOX_AGGREGATE_TYPE = "RESERVATION";

    private final UserRepository userRepository;
    private final ReservationRepository reservationRepository;
    private final GameSeatRepository gameSeatRepository;
    private final TestCardRepository testCardRepository;
    private final PaymentRepository paymentRepository;
    private final IdempotencyService idempotencyService;
    private final OutboxEventRepository outboxEventRepository;
    private final DatabaseClock databaseClock;
    private final PaymentProperties paymentProperties;
    private final PaymentRandom paymentRandom;
    private final PaymentProbe probe;
    private final EntityManager entityManager;

    public PaymentService(
            UserRepository userRepository,
            ReservationRepository reservationRepository,
            GameSeatRepository gameSeatRepository,
            TestCardRepository testCardRepository,
            PaymentRepository paymentRepository,
            IdempotencyService idempotencyService,
            OutboxEventRepository outboxEventRepository,
            DatabaseClock databaseClock,
            PaymentProperties paymentProperties,
            PaymentRandom paymentRandom,
            PaymentProbe probe,
            EntityManager entityManager
    ) {
        this.userRepository = userRepository;
        this.reservationRepository = reservationRepository;
        this.gameSeatRepository = gameSeatRepository;
        this.testCardRepository = testCardRepository;
        this.paymentRepository = paymentRepository;
        this.idempotencyService = idempotencyService;
        this.outboxEventRepository = outboxEventRepository;
        this.databaseClock = databaseClock;
        this.paymentProperties = paymentProperties;
        this.paymentRandom = paymentRandom;
        this.probe = probe;
        this.entityManager = entityManager;
    }

    /**
     * 잠금 순서: idempotency_keys → 요청 사용자 → game_seats → reservations → clock_timestamp().
     * Scheduler는 game_seats → reservations만 잠그고, 선점은 사용자 → game_seats → reservations를 잠근다.
     * 멱등 키를 먼저 잡아 같은 키의 동시 요청이 좌석 잠금 전에 직렬화되게 한다.
     */
    @Transactional
    public PaymentResponse pay(Long userId, Long reservationId, Long cardId, String idempotencyKey) {
        String key = idempotencyService.normalizeKey(idempotencyKey);
        String requestHash = requestHash(userId, reservationId, cardId);

        Reservation owned = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "예약을 찾을 수 없습니다."));
        if (!owned.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "예약을 찾을 수 없습니다.");
        }

        IdempotencyService.Claim claim = idempotencyService.claim(
                key, userId, reservationId, IdempotencyOperationType.PAYMENT, requestHash);
        if (claim.replay()) {
            return currentResult(userId, reservationId);
        }

        userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));

        Reservation preview = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "예약을 찾을 수 없습니다."));
        if (!preview.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "예약을 찾을 수 없습니다.");
        }

        GameSeat seat = lockAndRefreshSeat(preview.getGameSeatId());
        Reservation reservation = reservationRepository.findByIdForUpdate(reservationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "예약을 찾을 수 없습니다."));
        entityManager.refresh(reservation);
        if (!reservation.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "예약을 찾을 수 없습니다.");
        }

        Instant validatedAt = databaseClock.now();

        Optional<Payment> existingPayment = paymentRepository.findByReservationId(reservationId);
        if (existingPayment.isPresent()) {
            idempotencyService.complete(claim.key(), validatedAt);
            return toResponse(existingPayment.get(), reservation, seat);
        }

        if (reservation.getStatus() != ReservationStatus.HELD) {
            if (reservation.getStatus() == ReservationStatus.EXPIRED) {
                throw new BusinessException(ErrorCode.HOLD_EXPIRED);
            }
            throw new BusinessException(ErrorCode.RESERVATION_NOT_PAYABLE);
        }
        if (GameTimePolicy.isHoldExpired(validatedAt, reservation.getHoldExpiresAt())) {
            throw new BusinessException(ErrorCode.HOLD_EXPIRED);
        }

        TestCard card = testCardRepository.findByIdAndUserId(cardId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "카드를 찾을 수 없습니다."));

        Payment payment;
        if (CardExpiryPolicy.isExpired(validatedAt, card.getExpiresOn())) {
            payment = fail(reservation, seat, card, validatedAt, PaymentFailureReasons.CARD_EXPIRED);
        } else if (paymentRandom.shouldFail(paymentProperties.getFailureRate())) {
            payment = fail(reservation, seat, card, validatedAt, PaymentFailureReasons.MOCK_DECLINED);
        } else {
            payment = succeed(reservation, seat, card, validatedAt);
        }

        idempotencyService.complete(claim.key(), databaseClock.now());
        probe.afterWrites();
        return toResponse(payment, reservation, seat);
    }

    private Payment succeed(Reservation reservation, GameSeat seat, TestCard card, Instant processedAt) {
        reservation.confirm(processedAt);
        if (seat.getStatus() == GameSeatStatus.HELD) {
            seat.sell();
        }
        Payment payment = paymentRepository.saveAndFlush(new Payment(
                reservation.getId(),
                card.getId(),
                reservation.getUserId(),
                reservation.getPriceSnapshot(),
                PaymentStatus.SUCCEEDED,
                null,
                processedAt
        ));
        reservationRepository.saveAndFlush(reservation);
        gameSeatRepository.saveAndFlush(seat);
        outboxEventRepository.saveAndFlush(new OutboxEvent(
                UUID.randomUUID(),
                OUTBOX_EVENT_TYPE,
                OUTBOX_AGGREGATE_TYPE,
                reservation.getId(),
                confirmedPayload(reservation, payment),
                processedAt
        ));
        return payment;
    }

    private Payment fail(
            Reservation reservation,
            GameSeat seat,
            TestCard card,
            Instant processedAt,
            String reason
    ) {
        reservation.failPayment();
        if (seat.getStatus() == GameSeatStatus.HELD) {
            seat.release();
        }
        Payment payment = paymentRepository.saveAndFlush(new Payment(
                reservation.getId(),
                card.getId(),
                reservation.getUserId(),
                reservation.getPriceSnapshot(),
                PaymentStatus.FAILED,
                reason,
                processedAt
        ));
        reservationRepository.saveAndFlush(reservation);
        gameSeatRepository.saveAndFlush(seat);
        return payment;
    }

    private PaymentResponse currentResult(Long userId, Long reservationId) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "예약을 찾을 수 없습니다."));
        if (!reservation.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "예약을 찾을 수 없습니다.");
        }
        Payment payment = paymentRepository.findByReservationId(reservationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.INTERNAL_ERROR));
        GameSeat seat = gameSeatRepository.findById(reservation.getGameSeatId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "좌석을 찾을 수 없습니다."));
        return toResponse(payment, reservation, seat);
    }

    private PaymentResponse toResponse(Payment payment, Reservation reservation, GameSeat seat) {
        return new PaymentResponse(
                payment.getId(),
                reservation.getId(),
                payment.getCardId(),
                payment.getAmount(),
                payment.getStatus(),
                payment.getFailureReason(),
                reservation.getStatus(),
                seat.getStatus(),
                payment.getProcessedAt()
        );
    }

    private GameSeat lockAndRefreshSeat(Long gameSeatId) {
        GameSeat seat = gameSeatRepository.findByIdForUpdate(gameSeatId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SEAT_NOT_ON_SALE));
        entityManager.refresh(seat);
        return seat;
    }

    private String requestHash(Long userId, Long reservationId, Long cardId) {
        String canonical = "PAYMENT|" + userId + "|" + reservationId + "|" + cardId;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is required", ex);
        }
    }

    private String confirmedPayload(Reservation reservation, Payment payment) {
        return "{\"reservationId\":" + reservation.getId()
                + ",\"userId\":" + reservation.getUserId()
                + ",\"gameId\":" + reservation.getGameId()
                + ",\"gameSeatId\":" + reservation.getGameSeatId()
                + ",\"paymentId\":" + payment.getId()
                + ",\"amount\":" + payment.getAmount()
                + "}";
    }
}
