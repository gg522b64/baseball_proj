package com.baseball.ticket.seat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
import com.baseball.ticket.game.GameSectionPrice;
import com.baseball.ticket.game.GameSectionPriceRepository;
import com.baseball.ticket.seat.dto.BulkSeatRegistrationRequest;
import com.baseball.ticket.seat.dto.BulkSeatRegistrationResponse;
import com.baseball.ticket.seat.dto.SeatRangeRequest;
import com.baseball.ticket.seat.dto.SeatRegistrationFailureResponse;
import com.baseball.ticket.seat.dto.SeatRegistrationItemResponse;
import com.baseball.ticket.stadium.Section;
import com.baseball.ticket.stadium.SectionRepository;
import com.baseball.ticket.stadium.StadiumRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SeatBulkRegistrationService {

    static final int SEAT_LIMIT = 100;
    private static final int MAX_SECTION_CODE_LENGTH = 50;
    private static final int MAX_ROW_LABEL_LENGTH = 20;

    private static final String OUTCOME_SUCCESS = "SUCCESS";
    private static final String OUTCOME_DUPLICATE = "DUPLICATE";
    private static final String REASON_EXISTING_SEAT = "EXISTING_SEAT";
    private static final String REASON_LATER_RANGE = "LATER_RANGE";
    private static final String REASON_SECTION_NOT_FOUND = "SECTION_NOT_FOUND";

    private final StadiumRepository stadiumRepository;
    private final SectionRepository sectionRepository;
    private final SeatRepository seatRepository;
    private final GameRepository gameRepository;
    private final GameSectionPriceRepository gameSectionPriceRepository;
    private final GameSeatRepository gameSeatRepository;
    private final DatabaseClock databaseClock;
    private final SeatBulkRegistrationProbe probe;

    public SeatBulkRegistrationService(
            StadiumRepository stadiumRepository,
            SectionRepository sectionRepository,
            SeatRepository seatRepository,
            GameRepository gameRepository,
            GameSectionPriceRepository gameSectionPriceRepository,
            GameSeatRepository gameSeatRepository,
            DatabaseClock databaseClock,
            SeatBulkRegistrationProbe probe
    ) {
        this.stadiumRepository = stadiumRepository;
        this.sectionRepository = sectionRepository;
        this.seatRepository = seatRepository;
        this.gameRepository = gameRepository;
        this.gameSectionPriceRepository = gameSectionPriceRepository;
        this.gameSeatRepository = gameSeatRepository;
        this.databaseClock = databaseClock;
        this.probe = probe;
    }

    /**
     * 경기장 행을 잠근 뒤 DB 시각을 한 번 읽고, 새 물리 좌석과 조건에 맞는 game_seats를 같은 트랜잭션에서 저장한다.
     * 경기 등록도 같은 경기장 행을 먼저 잠근다.
     */
    @Transactional
    public BulkSeatRegistrationResponse register(Long stadiumId, BulkSeatRegistrationRequest request) {
        if (stadiumRepository.findByIdForUpdate(stadiumId).isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "경기장을 찾을 수 없습니다.");
        }
        Instant validatedAt = databaseClock.now();

        List<RangeWork> ranges = inspect(stadiumId, request.ranges());
        long limitQuantity = 0;
        for (RangeWork range : ranges) {
            limitQuantity += range.quantity();
            if (limitQuantity > SEAT_LIMIT) {
                throw new BusinessException(ErrorCode.SEAT_LIMIT_EXCEEDED);
            }
        }

        List<SeatRegistrationFailureResponse> failures = failuresOf(ranges);
        List<SeatHit> hits = classifySeats(ranges);
        Map<SeatKey, Long> createdSeatIds = insertNewSeats(hits);
        supplementGames(stadiumId, validatedAt, createdSeatIds);
        probe.afterWrites();

        hits.sort(Comparator
                .comparing(SeatHit::sectionCode)
                .thenComparing(SeatHit::rowLabel)
                .thenComparingInt(SeatHit::seatNumber)
                .thenComparingInt(SeatHit::rangeIndex));
        failures.sort(Comparator
                .comparingInt(SeatRegistrationFailureResponse::rangeIndex)
                .thenComparing(SeatRegistrationFailureResponse::reason));

        int successCount = (int) hits.stream().filter(hit -> OUTCOME_SUCCESS.equals(hit.outcome())).count();
        int duplicateCount = hits.size() - successCount;
        int failureCount = failures.size();
        return new BulkSeatRegistrationResponse(
                successCount + duplicateCount + failureCount,
                successCount,
                duplicateCount,
                failureCount,
                (int) limitQuantity,
                hits.stream().map(SeatHit::toResponse).toList(),
                List.copyOf(failures)
        );
    }

    private List<RangeWork> inspect(Long stadiumId, List<SeatRangeRequest> requests) {
        Set<String> resolvableCodes = new HashSet<>();
        for (SeatRangeRequest request : requests) {
            String code = trimToNull(request.sectionCode());
            if (code != null && code.length() <= MAX_SECTION_CODE_LENGTH) {
                resolvableCodes.add(code);
            }
        }
        Map<String, Long> sectionIds = new HashMap<>();
        if (!resolvableCodes.isEmpty()) {
            for (Section section : sectionRepository.findAllByStadiumIdAndCodeIn(stadiumId, resolvableCodes)) {
                sectionIds.put(section.getCode(), section.getId());
            }
        }

        List<RangeWork> ranges = new ArrayList<>();
        for (int index = 0; index < requests.size(); index++) {
            ranges.add(inspectRange(index, requests.get(index), sectionIds));
        }
        return ranges;
    }

    private RangeWork inspectRange(int index, SeatRangeRequest request, Map<String, Long> sectionIds) {
        String code = trimToNull(request.sectionCode());
        String row = request.rowLabel() == null ? null : request.rowLabel().trim();
        Integer from = request.seatFrom();
        Integer to = request.seatTo();
        boolean countable = from != null && to != null && from <= to;
        long quantity = countable ? (long) to - (long) from + 1 : 0L;

        String reason = null;
        if (from == null || to == null) {
            reason = "INVALID_RANGE";
        } else if (from > to) {
            reason = "REVERSE_RANGE";
        } else if (code == null) {
            reason = "INVALID_RANGE";
        } else if (code.length() > MAX_SECTION_CODE_LENGTH) {
            reason = "SECTION_CODE_TOO_LONG";
        } else if (from < 1) {
            reason = "SEAT_NUMBER_BELOW_ONE";
        } else if (row == null || row.isBlank()) {
            reason = "BLANK_ROW";
        } else if (row.length() > MAX_ROW_LABEL_LENGTH) {
            reason = "ROW_LABEL_TOO_LONG";
        }

        boolean codeResolvable = code != null && code.length() <= MAX_SECTION_CODE_LENGTH;
        Long sectionId = codeResolvable ? sectionIds.get(code) : null;
        boolean missingSection = codeResolvable && sectionId == null;
        return new RangeWork(index, code, row, from, to, sectionId, reason, missingSection, quantity);
    }

    private List<SeatRegistrationFailureResponse> failuresOf(List<RangeWork> ranges) {
        List<SeatRegistrationFailureResponse> failures = new ArrayList<>();
        Map<String, RangeWork> earliestMissingSection = new LinkedHashMap<>();
        for (RangeWork range : ranges) {
            if (range.rangeFailureReason() != null) {
                failures.add(range.failure(range.rangeFailureReason()));
            }
            if (range.missingSection()) {
                earliestMissingSection.merge(range.sectionCode(), range, (left, right) ->
                        left.index() <= right.index() ? left : right);
            }
        }
        for (RangeWork range : earliestMissingSection.values()) {
            failures.add(range.failure(REASON_SECTION_NOT_FOUND));
        }
        return failures;
    }

    private List<SeatHit> classifySeats(List<RangeWork> ranges) {
        Set<Long> sectionIds = new HashSet<>();
        for (RangeWork range : ranges) {
            if (range.expandable()) {
                sectionIds.add(range.sectionId());
            }
        }
        Set<SeatKey> existing = new HashSet<>();
        if (!sectionIds.isEmpty()) {
            for (Seat seat : seatRepository.findAllBySectionIdIn(sectionIds)) {
                existing.add(new SeatKey(seat.getSectionId(), seat.getRowLabel(), seat.getSeatNumber()));
            }
        }

        Set<SeatKey> seen = new HashSet<>();
        List<SeatHit> hits = new ArrayList<>();
        for (RangeWork range : ranges) {
            if (!range.expandable()) {
                continue;
            }
            for (int number = range.seatFrom(); number <= range.seatTo(); number++) {
                SeatKey key = new SeatKey(range.sectionId(), range.rowLabel(), number);
                if (seen.add(key)) {
                    if (existing.contains(key)) {
                        hits.add(range.hit(number, OUTCOME_DUPLICATE, REASON_EXISTING_SEAT));
                    } else {
                        hits.add(range.hit(number, OUTCOME_SUCCESS, null));
                    }
                } else {
                    hits.add(range.hit(number, OUTCOME_DUPLICATE, REASON_LATER_RANGE));
                }
            }
        }
        return hits;
    }

    private Map<SeatKey, Long> insertNewSeats(List<SeatHit> hits) {
        List<Seat> seats = new ArrayList<>();
        for (SeatHit hit : hits) {
            if (OUTCOME_SUCCESS.equals(hit.outcome())) {
                seats.add(new Seat(hit.sectionId(), hit.rowLabel(), hit.seatNumber()));
            }
        }
        Map<SeatKey, Long> createdIds = new HashMap<>();
        if (seats.isEmpty()) {
            return createdIds;
        }
        for (Seat seat : seatRepository.saveAllAndFlush(seats)) {
            createdIds.put(new SeatKey(seat.getSectionId(), seat.getRowLabel(), seat.getSeatNumber()), seat.getId());
        }
        return createdIds;
    }

    private void supplementGames(Long stadiumId, Instant validatedAt, Map<SeatKey, Long> createdSeatIds) {
        if (createdSeatIds.isEmpty()) {
            return;
        }
        List<Game> games = gameRepository.findAllByStadiumIdAndSalesStartsAtAfter(stadiumId, validatedAt);
        if (games.isEmpty()) {
            return;
        }
        Map<Long, Set<Long>> salesSectionsByGame = new HashMap<>();
        List<Long> gameIds = games.stream().map(Game::getId).toList();
        for (GameSectionPrice price : gameSectionPriceRepository.findAllByIdGameIdIn(gameIds)) {
            salesSectionsByGame
                    .computeIfAbsent(price.getId().getGameId(), ignored -> new HashSet<>())
                    .add(price.getId().getSectionId());
        }

        List<GameSeat> gameSeats = new ArrayList<>();
        for (Game game : games) {
            Set<Long> salesSections = salesSectionsByGame.getOrDefault(game.getId(), Set.of());
            for (Map.Entry<SeatKey, Long> created : createdSeatIds.entrySet()) {
                if (salesSections.contains(created.getKey().sectionId())) {
                    gameSeats.add(new GameSeat(game.getId(), created.getKey().sectionId(), created.getValue()));
                }
            }
        }
        if (!gameSeats.isEmpty()) {
            gameSeatRepository.saveAllAndFlush(gameSeats);
        }
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record SeatKey(Long sectionId, String rowLabel, Integer seatNumber) {
    }

    private record RangeWork(
            int index,
            String sectionCode,
            String rowLabel,
            Integer seatFrom,
            Integer seatTo,
            Long sectionId,
            String rangeFailureReason,
            boolean missingSection,
            long quantity
    ) {
        private boolean expandable() {
            return rangeFailureReason == null && !missingSection;
        }

        private SeatRegistrationFailureResponse failure(String reason) {
            return new SeatRegistrationFailureResponse(index, sectionCode, rowLabel, seatFrom, seatTo, reason);
        }

        private SeatHit hit(int seatNumber, String outcome, String reason) {
            return new SeatHit(index, sectionId, sectionCode, rowLabel, seatNumber, outcome, reason);
        }
    }

    private record SeatHit(
            int rangeIndex,
            Long sectionId,
            String sectionCode,
            String rowLabel,
            int seatNumber,
            String outcome,
            String reason
    ) {
        private SeatRegistrationItemResponse toResponse() {
            return new SeatRegistrationItemResponse(rangeIndex, sectionCode, rowLabel, seatNumber, outcome, reason);
        }
    }
}
