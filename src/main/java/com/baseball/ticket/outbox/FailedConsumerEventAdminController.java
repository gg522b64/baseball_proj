package com.baseball.ticket.outbox;

import java.util.List;

import com.baseball.ticket.outbox.dto.FailedConsumerEventDetailResponse;
import com.baseball.ticket.outbox.dto.FailedConsumerEventPayloadRequest;
import com.baseball.ticket.outbox.dto.FailedConsumerEventSummaryResponse;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 격리 이벤트 조회·수정·재처리는 ADMIN만 사용한다.
 */
@RestController
@RequestMapping("/api/v1/admin/failed-events")
public class FailedConsumerEventAdminController {

    private final FailedConsumerEventQueryService queryService;
    private final FailedConsumerEventReprocessService reprocessService;

    public FailedConsumerEventAdminController(
            FailedConsumerEventQueryService queryService,
            FailedConsumerEventReprocessService reprocessService
    ) {
        this.queryService = queryService;
        this.reprocessService = reprocessService;
    }

    @GetMapping
    public List<FailedConsumerEventSummaryResponse> list() {
        return queryService.list().stream()
                .map(FailedConsumerEventSummaryResponse::from)
                .toList();
    }

    @GetMapping("/metrics")
    public FailedConsumerEventMetrics metrics() {
        return queryService.metrics();
    }

    @GetMapping("/{id}")
    public FailedConsumerEventDetailResponse get(@PathVariable long id) {
        return FailedConsumerEventDetailResponse.from(queryService.get(id));
    }

    @PutMapping("/{id}/payload")
    public FailedConsumerEventDetailResponse replacePayload(
            @PathVariable long id,
            @RequestBody FailedConsumerEventPayloadRequest request
    ) {
        return FailedConsumerEventDetailResponse.from(reprocessService.replacePayload(id, request.payload()));
    }

    @PostMapping("/{id}/reprocess")
    public FailedConsumerEventSummaryResponse reprocess(@PathVariable long id) {
        return FailedConsumerEventSummaryResponse.from(reprocessService.reprocess(id));
    }
}
