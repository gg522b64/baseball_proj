package com.baseball.ticket.game;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.EntityManager;

import com.baseball.ticket.common.exception.BusinessException;
import com.baseball.ticket.common.exception.ErrorCode;
import com.baseball.ticket.common.time.DatabaseClock;
import com.baseball.ticket.game.dto.CreateGameRequest;
import com.baseball.ticket.game.dto.GameResponse;
import com.baseball.ticket.game.dto.SectionPriceRequest;
import com.baseball.ticket.game.dto.SectionPriceResponse;
import com.baseball.ticket.stadium.Section;
import com.baseball.ticket.stadium.SectionRepository;
import com.baseball.ticket.stadium.StadiumRepository;
import com.baseball.ticket.team.Team;
import com.baseball.ticket.team.TeamRepository;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GameRegistrationService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final StadiumRepository stadiumRepository;
    private final TeamRepository teamRepository;
    private final SectionRepository sectionRepository;
    private final GameRepository gameRepository;
    private final GameSectionPriceRepository gameSectionPriceRepository;
    private final DatabaseClock databaseClock;
    private final EntityManager entityManager;
    private final GameRegistrationProbe probe;

    public GameRegistrationService(
            StadiumRepository stadiumRepository,
            TeamRepository teamRepository,
            SectionRepository sectionRepository,
            GameRepository gameRepository,
            GameSectionPriceRepository gameSectionPriceRepository,
            DatabaseClock databaseClock,
            EntityManager entityManager,
            GameRegistrationProbe probe
    ) {
        this.stadiumRepository = stadiumRepository;
        this.teamRepository = teamRepository;
        this.sectionRepository = sectionRepository;
        this.gameRepository = gameRepository;
        this.gameSectionPriceRepository = gameSectionPriceRepository;
        this.databaseClock = databaseClock;
        this.entityManager = entityManager;
        this.probe = probe;
    }

    /**
     * 경기장 행, 홈 구단 행 순으로 잠근 뒤 DB 시각으로 등록 가능 여부를 판정한다.
     * 홈경기장 변경과 같은 잠금 순서를 쓰고, 좌석 등록과는 경기장 행 잠금으로 직렬화한다.
     */
    @Transactional
    public GameResponse register(CreateGameRequest request) {
        if (request.homeTeamId().equals(request.awayTeamId())) {
            throw new BusinessException(ErrorCode.GAME_TEAMS_MUST_DIFFER);
        }
        if (!teamRepository.existsById(request.awayTeamId())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "원정팀을 찾을 수 없습니다.");
        }

        stadiumRepository.findByIdForUpdate(request.stadiumId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "경기장을 찾을 수 없습니다."));
        Team homeTeam = teamRepository.findByIdForUpdate(request.homeTeamId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "홈팀을 찾을 수 없습니다."));

        Instant validatedAt = databaseClock.now();
        if (homeTeam.getHomeStadiumId() == null || !homeTeam.getHomeStadiumId().equals(request.stadiumId())) {
            throw new BusinessException(ErrorCode.HOME_STADIUM_MISMATCH);
        }
        if (!request.startsAt().isAfter(validatedAt)) {
            throw new BusinessException(ErrorCode.GAME_START_NOT_FUTURE);
        }

        Instant salesStartsAt = salesStartsAt(request.startsAt());
        if (!GameTimePolicy.canRegister(validatedAt, salesStartsAt)) {
            throw new BusinessException(ErrorCode.GAME_REGISTRATION_CLOSED);
        }
        if (gameRepository.existsByStadiumIdAndStartsAt(request.stadiumId(), request.startsAt())) {
            throw new BusinessException(ErrorCode.DUPLICATE_GAME);
        }

        List<SectionPriceRequest> prices = validateSectionPrices(request.stadiumId(), request.sectionPrices());
        try {
            Game game = gameRepository.saveAndFlush(new Game(
                    request.homeTeamId(),
                    request.awayTeamId(),
                    request.stadiumId(),
                    request.startsAt(),
                    salesStartsAt
            ));
            for (SectionPriceRequest price : prices) {
                gameSectionPriceRepository.save(new GameSectionPrice(
                        game.getId(),
                        request.stadiumId(),
                        price.sectionId(),
                        price.price()
                ));
            }
            gameSectionPriceRepository.flush();
            insertGameSeats(game.getId());
            probe.afterWrites();
            return toResponse(game, prices);
        } catch (DataIntegrityViolationException ex) {
            if (causedBy(ex, "uq_games_stadium_starts_at")) {
                throw new BusinessException(ErrorCode.DUPLICATE_GAME);
            }
            throw ex;
        }
    }

    static Instant salesStartsAt(Instant startsAt) {
        LocalDate gameDate = startsAt.atZone(KST).toLocalDate();
        return gameDate.minusDays(7).atStartOfDay(KST).toInstant();
    }

    private List<SectionPriceRequest> validateSectionPrices(Long stadiumId, List<SectionPriceRequest> prices) {
        Set<Long> seen = new HashSet<>();
        for (SectionPriceRequest price : prices) {
            if (!seen.add(price.sectionId())) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST, "같은 판매 구역을 중복 지정할 수 없습니다.");
            }
            Section section = sectionRepository.findById(price.sectionId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "구역을 찾을 수 없습니다."));
            if (!stadiumId.equals(section.getStadiumId())) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST, "판매 구역이 해당 경기장에 속하지 않습니다.");
            }
        }
        return prices;
    }

    private void insertGameSeats(Long gameId) {
        entityManager.flush();
        entityManager.createNativeQuery("""
                INSERT INTO game_seats (game_id, section_id, seat_id, status, created_at)
                SELECT gsp.game_id, s.section_id, s.id, 'AVAILABLE', clock_timestamp()
                FROM game_section_prices gsp
                JOIN seats s ON s.section_id = gsp.section_id
                WHERE gsp.game_id = :gameId
                """)
                .setParameter("gameId", gameId)
                .executeUpdate();
    }

    private boolean causedBy(Throwable error, String token) {
        Throwable current = error;
        while (current != null) {
            if (current.getMessage() != null && current.getMessage().contains(token)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private GameResponse toResponse(Game game, List<SectionPriceRequest> prices) {
        return new GameResponse(
                game.getId(),
                game.getHomeTeamId(),
                game.getAwayTeamId(),
                game.getStadiumId(),
                game.getStartsAt(),
                game.getSalesStartsAt(),
                game.getCreatedAt(),
                prices.stream()
                        .map(price -> new SectionPriceResponse(price.sectionId(), price.price()))
                        .toList()
        );
    }
}
