package com.baseball.ticket.team;

import java.time.Instant;
import java.util.List;

import com.baseball.ticket.common.exception.BusinessException;
import com.baseball.ticket.common.exception.ErrorCode;
import com.baseball.ticket.common.time.DatabaseClock;
import com.baseball.ticket.game.GameRepository;
import com.baseball.ticket.stadium.Stadium;
import com.baseball.ticket.stadium.StadiumRepository;
import com.baseball.ticket.team.dto.AssignHomeStadiumRequest;
import com.baseball.ticket.team.dto.CreateTeamRequest;
import com.baseball.ticket.team.dto.TeamResponse;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TeamService {

    private final TeamRepository teamRepository;
    private final StadiumRepository stadiumRepository;
    private final GameRepository gameRepository;
    private final DatabaseClock databaseClock;

    public TeamService(
            TeamRepository teamRepository,
            StadiumRepository stadiumRepository,
            GameRepository gameRepository,
            DatabaseClock databaseClock
    ) {
        this.teamRepository = teamRepository;
        this.stadiumRepository = stadiumRepository;
        this.gameRepository = gameRepository;
        this.databaseClock = databaseClock;
    }

    @Transactional
    public TeamResponse create(CreateTeamRequest request) {
        String name = request.name().trim();
        if (teamRepository.existsByName(name)) {
            throw new BusinessException(ErrorCode.DUPLICATE_TEAM);
        }
        try {
            Team saved = teamRepository.saveAndFlush(new Team(name, null));
            return toResponse(saved);
        } catch (DataIntegrityViolationException ex) {
            throw new BusinessException(ErrorCode.DUPLICATE_TEAM);
        }
    }

    @Transactional(readOnly = true)
    public List<TeamResponse> list() {
        return teamRepository.findAllByOrderByIdAsc().stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public TeamResponse get(Long teamId) {
        return teamRepository.findById(teamId)
                .map(this::toResponse)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "구단을 찾을 수 없습니다."));
    }

    /**
     * 잠금 순서는 이후 경기 등록과 맞춘다. 대상 경기장을 먼저 잠그고, 구단 행을 잠근 뒤
     * DB {@code clock_timestamp()}로 미래 홈경기만 확인한다.
     * 경기 등록은 같은 순서로 경기장 다음 홈 구단을 잠근 뒤 홈경기장을 읽어야 한다.
     */
    @Transactional
    public TeamResponse assignHomeStadium(Long teamId, AssignHomeStadiumRequest request) {
        Stadium stadium = stadiumRepository.findByIdForUpdate(request.stadiumId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "경기장을 찾을 수 없습니다."));
        Team team = teamRepository.findByIdForUpdate(teamId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "구단을 찾을 수 없습니다."));

        if (stadium.getId().equals(team.getHomeStadiumId())) {
            return toResponse(team);
        }

        Instant validatedAt = databaseClock.now();
        if (gameRepository.existsByHomeTeamIdAndStartsAtAfter(team.getId(), validatedAt)) {
            throw new BusinessException(ErrorCode.HOME_STADIUM_CHANGE_BLOCKED);
        }
        team.changeHomeStadium(stadium.getId());
        return toResponse(team);
    }

    private TeamResponse toResponse(Team team) {
        return new TeamResponse(team.getId(), team.getName(), team.getHomeStadiumId(), team.getCreatedAt());
    }
}
