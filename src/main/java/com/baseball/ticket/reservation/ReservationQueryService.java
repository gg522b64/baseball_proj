package com.baseball.ticket.reservation;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.baseball.ticket.common.exception.BusinessException;
import com.baseball.ticket.common.exception.ErrorCode;
import com.baseball.ticket.common.time.DatabaseClock;
import com.baseball.ticket.game.Game;
import com.baseball.ticket.game.GameRepository;
import com.baseball.ticket.game.GameSeat;
import com.baseball.ticket.game.GameSeatRepository;
import com.baseball.ticket.game.GameTimePolicy;
import com.baseball.ticket.payment.Payment;
import com.baseball.ticket.payment.PaymentRepository;
import com.baseball.ticket.payment.PaymentStatus;
import com.baseball.ticket.refund.Refund;
import com.baseball.ticket.refund.RefundRepository;
import com.baseball.ticket.reservation.dto.ReservationQueryResponse;
import com.baseball.ticket.seat.Seat;
import com.baseball.ticket.seat.SeatRepository;
import com.baseball.ticket.stadium.Section;
import com.baseball.ticket.stadium.SectionRepository;
import com.baseball.ticket.stadium.Stadium;
import com.baseball.ticket.stadium.StadiumRepository;
import com.baseball.ticket.team.Team;
import com.baseball.ticket.team.TeamRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 본인 예약 조회. 상태 전이나 Lazy 만료는 수행하지 않는다.
 * {@code cancellable}은 기존 취소 정책과 같은 조건으로만 계산한다.
 */
@Service
public class ReservationQueryService {

    private final ReservationRepository reservationRepository;
    private final GameRepository gameRepository;
    private final GameSeatRepository gameSeatRepository;
    private final SeatRepository seatRepository;
    private final SectionRepository sectionRepository;
    private final TeamRepository teamRepository;
    private final StadiumRepository stadiumRepository;
    private final PaymentRepository paymentRepository;
    private final RefundRepository refundRepository;
    private final DatabaseClock databaseClock;

    public ReservationQueryService(
            ReservationRepository reservationRepository,
            GameRepository gameRepository,
            GameSeatRepository gameSeatRepository,
            SeatRepository seatRepository,
            SectionRepository sectionRepository,
            TeamRepository teamRepository,
            StadiumRepository stadiumRepository,
            PaymentRepository paymentRepository,
            RefundRepository refundRepository,
            DatabaseClock databaseClock
    ) {
        this.reservationRepository = reservationRepository;
        this.gameRepository = gameRepository;
        this.gameSeatRepository = gameSeatRepository;
        this.seatRepository = seatRepository;
        this.sectionRepository = sectionRepository;
        this.teamRepository = teamRepository;
        this.stadiumRepository = stadiumRepository;
        this.paymentRepository = paymentRepository;
        this.refundRepository = refundRepository;
        this.databaseClock = databaseClock;
    }

    @Transactional(readOnly = true)
    public List<ReservationQueryResponse> listMine(Long userId) {
        List<Reservation> reservations = reservationRepository.findAllByUserIdOrderByCreatedAtDesc(userId);
        if (reservations.isEmpty()) {
            return List.of();
        }
        Instant now = databaseClock.now();
        QueryContext context = loadContext(reservations);
        return reservations.stream()
                .map(reservation -> toResponse(reservation, context, now))
                .toList();
    }

    @Transactional(readOnly = true)
    public ReservationQueryResponse getMine(Long userId, Long reservationId) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "예약을 찾을 수 없습니다."));
        if (!reservation.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "예약을 찾을 수 없습니다.");
        }
        Instant now = databaseClock.now();
        return toResponse(reservation, loadContext(List.of(reservation)), now);
    }

    private QueryContext loadContext(List<Reservation> reservations) {
        Set<Long> gameIds = new HashSet<>();
        Set<Long> gameSeatIds = new HashSet<>();
        Set<Long> reservationIds = new HashSet<>();
        for (Reservation reservation : reservations) {
            gameIds.add(reservation.getGameId());
            gameSeatIds.add(reservation.getGameSeatId());
            reservationIds.add(reservation.getId());
        }

        Map<Long, Game> games = new HashMap<>();
        Set<Long> teamIds = new HashSet<>();
        Set<Long> stadiumIds = new HashSet<>();
        for (Game game : gameRepository.findAllById(gameIds)) {
            games.put(game.getId(), game);
            teamIds.add(game.getHomeTeamId());
            teamIds.add(game.getAwayTeamId());
            stadiumIds.add(game.getStadiumId());
        }

        Map<Long, GameSeat> gameSeats = new HashMap<>();
        Set<Long> seatIds = new HashSet<>();
        Set<Long> sectionIds = new HashSet<>();
        for (GameSeat gameSeat : gameSeatRepository.findAllById(gameSeatIds)) {
            gameSeats.put(gameSeat.getId(), gameSeat);
            seatIds.add(gameSeat.getSeatId());
            sectionIds.add(gameSeat.getSectionId());
        }

        Map<Long, Seat> seats = new HashMap<>();
        for (Seat seat : seatRepository.findAllById(seatIds)) {
            seats.put(seat.getId(), seat);
        }
        Map<Long, Section> sections = new HashMap<>();
        for (Section section : sectionRepository.findAllById(sectionIds)) {
            sections.put(section.getId(), section);
        }
        Map<Long, Team> teams = new HashMap<>();
        for (Team team : teamRepository.findAllById(teamIds)) {
            teams.put(team.getId(), team);
        }
        Map<Long, Stadium> stadiums = new HashMap<>();
        for (Stadium stadium : stadiumRepository.findAllById(stadiumIds)) {
            stadiums.put(stadium.getId(), stadium);
        }
        Map<Long, Payment> payments = new HashMap<>();
        for (Payment payment : paymentRepository.findAllByReservationIdIn(reservationIds)) {
            payments.put(payment.getReservationId(), payment);
        }
        Map<Long, Refund> refunds = new HashMap<>();
        for (Refund refund : refundRepository.findAllByReservationIdIn(reservationIds)) {
            refunds.put(refund.getReservationId(), refund);
        }
        return new QueryContext(games, gameSeats, seats, sections, teams, stadiums, payments, refunds);
    }

    private ReservationQueryResponse toResponse(Reservation reservation, QueryContext context, Instant now) {
        Game game = require(context.games().get(reservation.getGameId()));
        GameSeat gameSeat = require(context.gameSeats().get(reservation.getGameSeatId()));
        Seat seat = require(context.seats().get(gameSeat.getSeatId()));
        Section section = require(context.sections().get(gameSeat.getSectionId()));
        Team home = context.teams().get(game.getHomeTeamId());
        Team away = context.teams().get(game.getAwayTeamId());
        Stadium stadium = context.stadiums().get(game.getStadiumId());
        Payment payment = context.payments().get(reservation.getId());
        Refund refund = context.refunds().get(reservation.getId());

        return new ReservationQueryResponse(
                reservation.getId(),
                reservation.getStatus(),
                game.getId(),
                game.getHomeTeamId(),
                home == null ? null : home.getName(),
                game.getAwayTeamId(),
                away == null ? null : away.getName(),
                game.getStadiumId(),
                stadium == null ? null : stadium.getName(),
                stadium == null ? null : stadium.getCity(),
                game.getStartsAt(),
                game.getSalesStartsAt(),
                seat.getId(),
                gameSeat.getId(),
                section.getCode(),
                section.getName(),
                seat.getRowLabel(),
                seat.getSeatNumber(),
                gameSeat.getStatus().name(),
                reservation.getPriceSnapshot(),
                reservation.getHeldAt(),
                reservation.getHoldExpiresAt(),
                reservation.getConfirmedAt(),
                reservation.getCancelledAt(),
                payment == null ? null : payment.getId(),
                payment == null ? null : payment.getStatus(),
                payment == null ? null : payment.getFailureReason(),
                refund == null ? null : refund.getId(),
                refund == null ? null : refund.getStatus(),
                refund == null ? null : refund.getRequestedAt(),
                refund == null ? null : refund.getCompletedAt(),
                isCancellable(reservation, payment, game, now)
        );
    }

    private boolean isCancellable(Reservation reservation, Payment payment, Game game, Instant now) {
        return reservation.getStatus() == ReservationStatus.CONFIRMED
                && payment != null
                && payment.getStatus() == PaymentStatus.SUCCEEDED
                && GameTimePolicy.isCancelOpen(now, game.getStartsAt());
    }

    private <T> T require(T value) {
        if (value == null) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR);
        }
        return value;
    }

    private record QueryContext(
            Map<Long, Game> games,
            Map<Long, GameSeat> gameSeats,
            Map<Long, Seat> seats,
            Map<Long, Section> sections,
            Map<Long, Team> teams,
            Map<Long, Stadium> stadiums,
            Map<Long, Payment> payments,
            Map<Long, Refund> refunds
    ) {
    }
}
