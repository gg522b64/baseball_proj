package com.baseball.ticket.game;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;

import com.baseball.ticket.common.exception.BusinessException;
import com.baseball.ticket.common.exception.ErrorCode;
import com.baseball.ticket.common.time.DatabaseClock;
import com.baseball.ticket.game.dto.GameResponse;
import com.baseball.ticket.game.dto.GameSeatResponse;
import com.baseball.ticket.game.dto.PublicGameResponse;
import com.baseball.ticket.game.dto.PublicSectionPriceResponse;
import com.baseball.ticket.game.dto.SectionPriceResponse;
import com.baseball.ticket.stadium.Section;
import com.baseball.ticket.stadium.SectionRepository;
import com.baseball.ticket.stadium.Stadium;
import com.baseball.ticket.stadium.StadiumRepository;
import com.baseball.ticket.team.Team;
import com.baseball.ticket.team.TeamRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GameQueryService {

    private final GameRepository gameRepository;
    private final GameSectionPriceRepository gameSectionPriceRepository;
    private final TeamRepository teamRepository;
    private final StadiumRepository stadiumRepository;
    private final SectionRepository sectionRepository;
    private final DatabaseClock databaseClock;
    private final EntityManager entityManager;

    public GameQueryService(
            GameRepository gameRepository,
            GameSectionPriceRepository gameSectionPriceRepository,
            TeamRepository teamRepository,
            StadiumRepository stadiumRepository,
            SectionRepository sectionRepository,
            DatabaseClock databaseClock,
            EntityManager entityManager
    ) {
        this.gameRepository = gameRepository;
        this.gameSectionPriceRepository = gameSectionPriceRepository;
        this.teamRepository = teamRepository;
        this.stadiumRepository = stadiumRepository;
        this.sectionRepository = sectionRepository;
        this.databaseClock = databaseClock;
        this.entityManager = entityManager;
    }

    @Transactional(readOnly = true)
    public List<GameResponse> list() {
        List<Game> games = gameRepository.findAllByOrderByStartsAtAscIdAsc();
        Map<Long, List<SectionPriceResponse>> pricesByGame = adminPricesByGame(gameIds(games));
        return games.stream()
                .map(game -> toAdminResponse(game, pricesByGame.getOrDefault(game.getId(), List.of())))
                .toList();
    }

    @Transactional(readOnly = true)
    public GameResponse get(Long gameId) {
        Game game = requireGame(gameId);
        return toAdminResponse(game, adminPricesByGame(List.of(game.getId())).getOrDefault(game.getId(), List.of()));
    }

    @Transactional(readOnly = true)
    public List<PublicGameResponse> listPublic() {
        List<Game> games = gameRepository.findAllByOrderByStartsAtAscIdAsc();
        return toPublicResponses(games);
    }

    @Transactional(readOnly = true)
    public PublicGameResponse getPublic(Long gameId) {
        return toPublicResponses(List.of(requireGame(gameId))).get(0);
    }

    /**
     * 경기장 물리 좌석을 조회한다. {@code sectionId}가 있으면 그 구역만 반환한다.
     * 미판매 구역과 {@code game_seats}가 없는 좌석은 조회되지만 reservable=false다.
     */
    @Transactional(readOnly = true)
    public List<GameSeatResponse> listSeats(Long gameId, Long sectionId) {
        Game game = requireGame(gameId);
        if (sectionId != null) {
            Section section = sectionRepository.findById(sectionId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "구역을 찾을 수 없습니다."));
            if (!game.getStadiumId().equals(section.getStadiumId())) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "구역을 찾을 수 없습니다.");
            }
        }

        Instant now = databaseClock.now();
        boolean salesOpen = GameTimePolicy.isHoldWindowOpen(now, game.getSalesStartsAt(), game.getStartsAt());

        String sql = """
                SELECT s.id, sec.code, s.row_label, s.seat_number, gsp.price, gs.status
                FROM seats s
                JOIN sections sec ON sec.id = s.section_id
                LEFT JOIN game_section_prices gsp
                  ON gsp.game_id = :gameId AND gsp.section_id = s.section_id
                LEFT JOIN game_seats gs
                  ON gs.game_id = :gameId AND gs.seat_id = s.id
                """;
        if (sectionId != null) {
            sql += " AND gs.section_id = :sectionId";
        }
        sql += " WHERE sec.stadium_id = :stadiumId";
        if (sectionId != null) {
            sql += " AND s.section_id = :sectionId";
        }
        sql += " ORDER BY sec.code, s.row_label, s.seat_number";

        Query query = entityManager.createNativeQuery(sql)
                .setParameter("gameId", gameId)
                .setParameter("stadiumId", game.getStadiumId());
        if (sectionId != null) {
            query.setParameter("sectionId", sectionId);
        }

        @SuppressWarnings("unchecked")
        List<Object[]> rows = query.getResultList();
        return rows.stream().map(row -> toSeatResponse(row, salesOpen)).toList();
    }

    private GameSeatResponse toSeatResponse(Object[] row, boolean salesOpen) {
        Integer price = row[4] == null ? null : ((Number) row[4]).intValue();
        String status = row[5] == null ? null : row[5].toString();
        boolean onSale = price != null;
        boolean reservable = salesOpen && onSale && "AVAILABLE".equals(status);
        return new GameSeatResponse(
                ((Number) row[0]).longValue(),
                row[1].toString(),
                row[2].toString(),
                ((Number) row[3]).intValue(),
                onSale,
                price,
                status,
                reservable
        );
    }

    private List<PublicGameResponse> toPublicResponses(List<Game> games) {
        if (games.isEmpty()) {
            return List.of();
        }
        Map<Long, Team> teams = teamsById(games);
        Map<Long, Stadium> stadiums = stadiumsById(games);
        Map<Long, List<GameSectionPrice>> pricesByGame = pricesByGame(gameIds(games));
        Map<Long, Section> sections = sectionsById(pricesByGame);

        List<PublicGameResponse> responses = new ArrayList<>();
        for (Game game : games) {
            Team home = teams.get(game.getHomeTeamId());
            Team away = teams.get(game.getAwayTeamId());
            Stadium stadium = stadiums.get(game.getStadiumId());
            List<PublicSectionPriceResponse> prices = pricesByGame.getOrDefault(game.getId(), List.of()).stream()
                    .map(price -> {
                        Section section = sections.get(price.getId().getSectionId());
                        return new PublicSectionPriceResponse(
                                price.getId().getSectionId(),
                                section == null ? null : section.getCode(),
                                price.getPrice()
                        );
                    })
                    .toList();
            responses.add(new PublicGameResponse(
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
                    prices
            ));
        }
        return responses;
    }

    private Map<Long, List<SectionPriceResponse>> adminPricesByGame(List<Long> gameIds) {
        Map<Long, List<SectionPriceResponse>> pricesByGame = new HashMap<>();
        for (GameSectionPrice price : loadPrices(gameIds)) {
            pricesByGame
                    .computeIfAbsent(price.getId().getGameId(), ignored -> new ArrayList<>())
                    .add(new SectionPriceResponse(price.getId().getSectionId(), price.getPrice()));
        }
        return pricesByGame;
    }

    private Map<Long, List<GameSectionPrice>> pricesByGame(List<Long> gameIds) {
        Map<Long, List<GameSectionPrice>> pricesByGame = new HashMap<>();
        for (GameSectionPrice price : loadPrices(gameIds)) {
            pricesByGame
                    .computeIfAbsent(price.getId().getGameId(), ignored -> new ArrayList<>())
                    .add(price);
        }
        return pricesByGame;
    }

    private List<GameSectionPrice> loadPrices(List<Long> gameIds) {
        if (gameIds.isEmpty()) {
            return List.of();
        }
        return gameSectionPriceRepository.findAllByIdGameIdIn(gameIds);
    }

    private Map<Long, Team> teamsById(List<Game> games) {
        Set<Long> ids = new HashSet<>();
        for (Game game : games) {
            ids.add(game.getHomeTeamId());
            ids.add(game.getAwayTeamId());
        }
        Map<Long, Team> teams = new HashMap<>();
        for (Team team : teamRepository.findAllById(ids)) {
            teams.put(team.getId(), team);
        }
        return teams;
    }

    private Map<Long, Stadium> stadiumsById(List<Game> games) {
        Set<Long> ids = new HashSet<>();
        for (Game game : games) {
            ids.add(game.getStadiumId());
        }
        Map<Long, Stadium> stadiums = new HashMap<>();
        for (Stadium stadium : stadiumRepository.findAllById(ids)) {
            stadiums.put(stadium.getId(), stadium);
        }
        return stadiums;
    }

    private Map<Long, Section> sectionsById(Map<Long, List<GameSectionPrice>> pricesByGame) {
        Set<Long> ids = new HashSet<>();
        for (List<GameSectionPrice> prices : pricesByGame.values()) {
            for (GameSectionPrice price : prices) {
                ids.add(price.getId().getSectionId());
            }
        }
        Map<Long, Section> sections = new HashMap<>();
        if (ids.isEmpty()) {
            return sections;
        }
        for (Section section : sectionRepository.findAllById(ids)) {
            sections.put(section.getId(), section);
        }
        return sections;
    }

    private List<Long> gameIds(List<Game> games) {
        return games.stream().map(Game::getId).toList();
    }

    private Game requireGame(Long gameId) {
        return gameRepository.findById(gameId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "경기를 찾을 수 없습니다."));
    }

    private GameResponse toAdminResponse(Game game, List<SectionPriceResponse> prices) {
        return new GameResponse(
                game.getId(),
                game.getHomeTeamId(),
                game.getAwayTeamId(),
                game.getStadiumId(),
                game.getStartsAt(),
                game.getSalesStartsAt(),
                game.getCreatedAt(),
                prices
        );
    }
}
