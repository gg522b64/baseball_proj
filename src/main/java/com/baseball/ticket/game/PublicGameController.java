package com.baseball.ticket.game;

import java.util.List;

import com.baseball.ticket.game.dto.GameSeatResponse;
import com.baseball.ticket.game.dto.PublicGameResponse;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/games")
public class PublicGameController {

    private final GameQueryService gameQueryService;

    public PublicGameController(GameQueryService gameQueryService) {
        this.gameQueryService = gameQueryService;
    }

    @GetMapping
    public List<PublicGameResponse> list() {
        return gameQueryService.listPublic();
    }

    @GetMapping("/{gameId}")
    public PublicGameResponse get(@PathVariable Long gameId) {
        return gameQueryService.getPublic(gameId);
    }

    @GetMapping("/{gameId}/seats")
    public List<GameSeatResponse> listSeats(
            @PathVariable Long gameId,
            @RequestParam(required = false) Long sectionId
    ) {
        return gameQueryService.listSeats(gameId, sectionId);
    }
}
