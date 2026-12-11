package com.baseball.ticket.seat;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SeatRepository extends JpaRepository<Seat, Long> {

    List<Seat> findAllBySectionIdOrderByRowLabelAscSeatNumberAsc(Long sectionId);

    List<Seat> findAllBySectionIdIn(Collection<Long> sectionIds);

    boolean existsBySectionIdAndRowLabelAndSeatNumber(Long sectionId, String rowLabel, Integer seatNumber);
}
