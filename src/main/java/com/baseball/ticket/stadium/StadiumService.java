package com.baseball.ticket.stadium;

import java.util.List;

import com.baseball.ticket.common.exception.BusinessException;
import com.baseball.ticket.common.exception.ErrorCode;
import com.baseball.ticket.stadium.dto.CreateStadiumRequest;
import com.baseball.ticket.stadium.dto.StadiumResponse;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StadiumService {

    private final StadiumRepository stadiumRepository;

    public StadiumService(StadiumRepository stadiumRepository) {
        this.stadiumRepository = stadiumRepository;
    }

    @Transactional
    public StadiumResponse create(CreateStadiumRequest request) {
        String name = request.name().trim();
        String city = request.city().trim();
        if (stadiumRepository.existsByNameAndCity(name, city)) {
            throw new BusinessException(ErrorCode.DUPLICATE_STADIUM);
        }
        try {
            Stadium saved = stadiumRepository.saveAndFlush(
                    new Stadium(name, city, request.referenceCapacity())
            );
            return toResponse(saved);
        } catch (DataIntegrityViolationException ex) {
            throw new BusinessException(ErrorCode.DUPLICATE_STADIUM);
        }
    }

    @Transactional(readOnly = true)
    public List<StadiumResponse> list() {
        return stadiumRepository.findAllByOrderByIdAsc().stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public StadiumResponse get(Long stadiumId) {
        return stadiumRepository.findById(stadiumId)
                .map(this::toResponse)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "경기장을 찾을 수 없습니다."));
    }

    private StadiumResponse toResponse(Stadium stadium) {
        return new StadiumResponse(
                stadium.getId(),
                stadium.getName(),
                stadium.getCity(),
                stadium.getReferenceCapacity(),
                stadium.getCreatedAt()
        );
    }
}
