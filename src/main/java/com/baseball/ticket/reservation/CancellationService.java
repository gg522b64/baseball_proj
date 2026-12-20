package com.baseball.ticket.reservation;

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
import com.baseball.ticket.game.Game;
import com.baseball.ticket.game.GameRepository;
import com.baseball.ticket.game.GameSeat;
import com.baseball.ticket.game.GameSeatRepository;
import com.baseball.ticket.game.GameSeatStatus;
import com.baseball.ticket.game.GameTimePolicy;
import com.baseball.ticket.outbox.OutboxEvent;
import com.baseball.ticket.outbox.OutboxEventRepository;
import com.baseball.ticket.payment.IdempotencyOperationType;
import com.baseball.ticket.payment.IdempotencyService;
import com.baseball.ticket.payment.Payment;
import com.baseball.ticket.payment.PaymentRepository;
import com.baseball.ticket.payment.PaymentStatus;
import com.baseball.ticket.refund.Refund;
import com.baseball.ticket.refund.RefundRepository;
import com.baseball.ticket.reservation.dto.CancellationResponse;
import com.baseball.ticket.user.UserRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CancellationService {

    static final String OUTBOX_EVENT_TYPE = "REFUND_REQUESTED";
    static final String OUTBOX_AGGREGATE_TYPE = "RESERVATION";

    private final UserRepository userRepository;
    private final ReservationRepository reservationRepository;
    private final GameSeatRepository gameSeatRepository;
    private final GameRepository gameRepository;
    private final PaymentRepository paymentRepository;
    private final RefundRepository refundRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final IdempotencyService idempotencyService;
    private final DatabaseClock databaseClock;
    private final CancellationProbe probe;
    private final EntityManager entityManager;

    public CancellationService(
            UserRepository userRepository,
            ReservationRepository reservationRepository,
            GameSeatRepository gameSeatRepository,
            GameRepository gameRepository,
            PaymentRepository paymentRepository,
            RefundRepository refundRepository,
            OutboxEventRepository outboxEventRepository,
            IdempotencyService idempotencyService,
            DatabaseClock databaseClock,
            CancellationProbe probe,
            EntityManager entityManager
    ) {
        this.userRepository = userRepository;
        this.reservationRepository = reservationRepository;
        this.gameSeatRepository = gameSeatRepository;
        this.gameRepository = gameRepository;
        this.paymentRepository = paymentRepository;
        this.refundRepository = refundRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.idempotencyService = idempotencyService;
        this.databaseClock = databaseClock;
        this.probe = probe;
        this.entityManager = entityManager;
    }

    /**
     * 잠금 순서: idempotency_keys → 요청 사용자 → game_seats → reservations → clock_timestamp().
     * 결제와 같은 순서이며, Scheduler는 game_seats → reservations만 잠근다.
     */
    @Transactional
    public CancellationResponse cancel(Long userId, Long reservationId, String idempotencyKey) {
        String key = idempotencyService.normalizeKey(idempotencyKey);
        String requestHash = requestHash(userId, reservationId);

        Reservation owned = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "예약을 찾을 수 없습니다."));
        if (!owned.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "예약을 찾을 수 없습니다.");
        }

        IdempotencyService.Claim claim = idempotencyService.claim(
                key, userId, reservationId, IdempotencyOperationType.CANCELLATION, requestHash);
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

        Optional<Refund> existingRefund = refundRepository.findByReservationId(reservationId);
        if (reservation.getStatus() == ReservationStatus.CANCELLED && existingRefund.isPresent()) {
            idempotencyService.complete(claim.key(), validatedAt);
            return toResponse(reservation, seat, existingRefund.get());
        }

        if (reservation.getStatus() != ReservationStatus.CONFIRMED) {
            throw new BusinessException(ErrorCode.RESERVATION_NOT_CANCELLABLE);
        }

        Payment payment = paymentRepository.findByReservationId(reservationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PAYMENT_NOT_SUCCEEDED));
        if (payment.getStatus() != PaymentStatus.SUCCEEDED) {
            throw new BusinessException(ErrorCode.PAYMENT_NOT_SUCCEEDED);
        }

        Game game = gameRepository.findById(reservation.getGameId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "경기를 찾을 수 없습니다."));
        if (!GameTimePolicy.isCancelOpen(validatedAt, game.getStartsAt())) {
            throw new BusinessException(ErrorCode.CANCELLATION_CLOSED);
        }

        reservation.cancel(validatedAt);
        if (seat.getStatus() == GameSeatStatus.SOLD) {
            seat.release();
        }
        Refund refund = refundRepository.saveAndFlush(new Refund(payment.getId(), reservation.getId(), validatedAt));
        reservationRepository.saveAndFlush(reservation);
        gameSeatRepository.saveAndFlush(seat);
        outboxEventRepository.saveAndFlush(new OutboxEvent(
                UUID.randomUUID(),
                OUTBOX_EVENT_TYPE,
                OUTBOX_AGGREGATE_TYPE,
                reservation.getId(),
                refundPayload(reservation, payment, refund),
                validatedAt
        ));

        idempotencyService.complete(claim.key(), databaseClock.now());
        probe.afterWrites();
        return toResponse(reservation, seat, refund);
    }

    private CancellationResponse currentResult(Long userId, Long reservationId) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "예약을 찾을 수 없습니다."));
        if (!reservation.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "예약을 찾을 수 없습니다.");
        }
        Refund refund = refundRepository.findByReservationId(reservationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.INTERNAL_ERROR));
        GameSeat seat = gameSeatRepository.findById(reservation.getGameSeatId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "좌석을 찾을 수 없습니다."));
        return toResponse(reservation, seat, refund);
    }

    private CancellationResponse toResponse(Reservation reservation, GameSeat seat, Refund refund) {
        return new CancellationResponse(
                reservation.getId(),
                reservation.getStatus(),
                seat.getStatus(),
                refund.getPaymentId(),
                refund.getId(),
                refund.getStatus(),
                reservation.getCancelledAt(),
                refund.getRequestedAt()
        );
    }

    private GameSeat lockAndRefreshSeat(Long gameSeatId) {
        GameSeat seat = gameSeatRepository.findByIdForUpdate(gameSeatId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SEAT_NOT_ON_SALE));
        entityManager.refresh(seat);
        return seat;
    }

    private String requestHash(Long userId, Long reservationId) {
        String canonical = "CANCELLATION|" + userId + "|" + reservationId;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is required", ex);
        }
    }

    private String refundPayload(Reservation reservation, Payment payment, Refund refund) {
        return "{\"reservationId\":" + reservation.getId()
                + ",\"userId\":" + reservation.getUserId()
                + ",\"gameId\":" + reservation.getGameId()
                + ",\"gameSeatId\":" + reservation.getGameSeatId()
                + ",\"paymentId\":" + payment.getId()
                + ",\"refundId\":" + refund.getId()
                + ",\"amount\":" + payment.getAmount()
                + ",\"refundStatus\":\"" + refund.getStatus().name()
                + "\"}";
    }
}
