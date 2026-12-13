package com.baseball.ticket.stadium;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StadiumRepository extends JpaRepository<Stadium, Long> {

    Optional<Stadium> findByNameAndCity(String name, String city);

    boolean existsByNameAndCity(String name, String city);

    List<Stadium> findAllByOrderByIdAsc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Stadium s WHERE s.id = :id")
    Optional<Stadium> findByIdForUpdate(@Param("id") Long id);
}
