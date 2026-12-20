package com.baseball.ticket.payment;

import java.util.List;

import jakarta.validation.Valid;

import com.baseball.ticket.auth.AuthenticatedUser;
import com.baseball.ticket.payment.dto.CardResponse;
import com.baseball.ticket.payment.dto.RegisterCardRequest;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/cards")
public class TestCardController {

    private final TestCardService testCardService;

    public TestCardController(TestCardService testCardService) {
        this.testCardService = testCardService;
    }

    @PostMapping
    public ResponseEntity<CardResponse> register(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody RegisterCardRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(testCardService.register(user.userId(), request));
    }

    @GetMapping
    public List<CardResponse> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return testCardService.list(user.userId());
    }
}
