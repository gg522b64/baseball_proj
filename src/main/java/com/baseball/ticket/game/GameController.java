package com.baseball.ticket.game;

import java.util.List;

import jakarta.validation.Valid;

import com.baseball.ticket.game.dto.CreateGameRequest;
import com.baseball.ticket.game.dto.GameResponse;
import com.baseball.ticket.game.dto.GameSeatResponse;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/games")
public class GameController {

    private final GameRegistrationService gameRegistrationService;
    private final GameQueryService gameQueryService;

    public GameController(GameRegistrationService gameRegistrationService, GameQueryService gameQueryService) {
        this.gameRegistrationService = gameRegistrationService;
        this.gameQueryService = gameQueryService;
    }

    @PostMapping
    public ResponseEntity<GameResponse> register(@Valid @RequestBody CreateGameRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(gameRegistrationService.register(request));
    }

    @GetMapping
    public List<GameResponse> list() {
        return gameQueryService.list();
    }

    @GetMapping("/{gameId}")
    public GameResponse get(@PathVariable Long gameId) {
        return gameQueryService.get(gameId);
    }

    @GetMapping("/{gameId}/seats")
    public List<GameSeatResponse> listSeats(@PathVariable Long gameId) {
        return gameQueryService.listSeats(gameId, null);
    }
}
