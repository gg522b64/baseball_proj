package com.baseball.ticket.payment;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface TestCardRepository extends JpaRepository<TestCard, Long> {

    List<TestCard> findAllByUserIdOrderByCreatedAtDesc(Long userId);

    Optional<TestCard> findByIdAndUserId(Long id, Long userId);
}
