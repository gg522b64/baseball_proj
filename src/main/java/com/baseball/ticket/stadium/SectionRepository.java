package com.baseball.ticket.stadium;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SectionRepository extends JpaRepository<Section, Long> {

    List<Section> findAllByStadiumIdOrderByCodeAsc(Long stadiumId);

    Optional<Section> findByStadiumIdAndCode(Long stadiumId, String code);

    List<Section> findAllByStadiumIdAndCodeIn(Long stadiumId, Collection<String> codes);
}
