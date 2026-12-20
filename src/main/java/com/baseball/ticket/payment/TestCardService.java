package com.baseball.ticket.payment;

import java.util.List;

import com.baseball.ticket.common.exception.BusinessException;
import com.baseball.ticket.common.exception.ErrorCode;
import com.baseball.ticket.common.time.DatabaseClock;
import com.baseball.ticket.payment.dto.CardResponse;
import com.baseball.ticket.payment.dto.RegisterCardRequest;
import com.baseball.ticket.user.UserRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TestCardService {

    private final UserRepository userRepository;
    private final TestCardRepository testCardRepository;
    private final DatabaseClock databaseClock;

    public TestCardService(
            UserRepository userRepository,
            TestCardRepository testCardRepository,
            DatabaseClock databaseClock
    ) {
        this.userRepository = userRepository;
        this.testCardRepository = testCardRepository;
        this.databaseClock = databaseClock;
    }

    @Transactional
    public CardResponse register(Long userId, RegisterCardRequest request) {
        userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
        if (CardExpiryPolicy.isExpired(databaseClock.now(), request.expiresOn())) {
            throw new BusinessException(ErrorCode.CARD_EXPIRED);
        }
        String last4 = request.cardNumber().substring(12);
        TestCard saved = testCardRepository.saveAndFlush(new TestCard(
                userId,
                request.alias().trim(),
                last4,
                request.expiresOn(),
                request.brand()
        ));
        return CardResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<CardResponse> list(Long userId) {
        userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
        return testCardRepository.findAllByUserIdOrderByCreatedAtDesc(userId).stream()
                .map(CardResponse::from)
                .toList();
    }
}
