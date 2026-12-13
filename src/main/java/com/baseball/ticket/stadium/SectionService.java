package com.baseball.ticket.stadium;

import java.util.List;

import com.baseball.ticket.common.exception.BusinessException;
import com.baseball.ticket.common.exception.ErrorCode;
import com.baseball.ticket.stadium.dto.CreateSectionRequest;
import com.baseball.ticket.stadium.dto.SectionResponse;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SectionService {

    private final StadiumRepository stadiumRepository;
    private final SectionRepository sectionRepository;

    public SectionService(StadiumRepository stadiumRepository, SectionRepository sectionRepository) {
        this.stadiumRepository = stadiumRepository;
        this.sectionRepository = sectionRepository;
    }

    @Transactional
    public SectionResponse create(Long stadiumId, CreateSectionRequest request) {
        requireStadium(stadiumId);
        String code = request.code().trim();
        String name = request.name().trim();
        if (sectionRepository.findByStadiumIdAndCode(stadiumId, code).isPresent()) {
            throw new BusinessException(ErrorCode.DUPLICATE_SECTION);
        }
        try {
            Section saved = sectionRepository.saveAndFlush(new Section(stadiumId, code, name));
            return toResponse(saved);
        } catch (DataIntegrityViolationException ex) {
            throw new BusinessException(ErrorCode.DUPLICATE_SECTION);
        }
    }

    @Transactional(readOnly = true)
    public List<SectionResponse> list(Long stadiumId) {
        requireStadium(stadiumId);
        return sectionRepository.findAllByStadiumIdOrderByCodeAsc(stadiumId).stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public SectionResponse get(Long stadiumId, Long sectionId) {
        requireStadium(stadiumId);
        Section section = sectionRepository.findById(sectionId)
                .filter(found -> stadiumId.equals(found.getStadiumId()))
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "구역을 찾을 수 없습니다."));
        return toResponse(section);
    }

    private void requireStadium(Long stadiumId) {
        if (!stadiumRepository.existsById(stadiumId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "경기장을 찾을 수 없습니다.");
        }
    }

    private SectionResponse toResponse(Section section) {
        return new SectionResponse(
                section.getId(),
                section.getStadiumId(),
                section.getCode(),
                section.getName(),
                section.getCreatedAt()
        );
    }
}
