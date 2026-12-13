package com.baseball.ticket.stadium;

import java.util.List;

import jakarta.validation.Valid;

import com.baseball.ticket.stadium.dto.CreateSectionRequest;
import com.baseball.ticket.stadium.dto.CreateStadiumRequest;
import com.baseball.ticket.stadium.dto.SectionResponse;
import com.baseball.ticket.stadium.dto.StadiumResponse;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/stadiums")
public class StadiumController {

    private final StadiumService stadiumService;
    private final SectionService sectionService;

    public StadiumController(StadiumService stadiumService, SectionService sectionService) {
        this.stadiumService = stadiumService;
        this.sectionService = sectionService;
    }

    @PostMapping
    public ResponseEntity<StadiumResponse> create(@Valid @RequestBody CreateStadiumRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(stadiumService.create(request));
    }

    @GetMapping
    public List<StadiumResponse> list() {
        return stadiumService.list();
    }

    @GetMapping("/{stadiumId}")
    public StadiumResponse get(@PathVariable Long stadiumId) {
        return stadiumService.get(stadiumId);
    }

    @PostMapping("/{stadiumId}/sections")
    public ResponseEntity<SectionResponse> createSection(
            @PathVariable Long stadiumId,
            @Valid @RequestBody CreateSectionRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(sectionService.create(stadiumId, request));
    }

    @GetMapping("/{stadiumId}/sections")
    public List<SectionResponse> listSections(@PathVariable Long stadiumId) {
        return sectionService.list(stadiumId);
    }

    @GetMapping("/{stadiumId}/sections/{sectionId}")
    public SectionResponse getSection(@PathVariable Long stadiumId, @PathVariable Long sectionId) {
        return sectionService.get(stadiumId, sectionId);
    }
}
