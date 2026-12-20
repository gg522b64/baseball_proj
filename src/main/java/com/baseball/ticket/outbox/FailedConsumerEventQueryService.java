package com.baseball.ticket.outbox;

import java.util.List;

import com.baseball.ticket.common.exception.BusinessException;
import com.baseball.ticket.common.exception.ErrorCode;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FailedConsumerEventQueryService {

    private final FailedConsumerEventRepository failedConsumerEventRepository;

    public FailedConsumerEventQueryService(FailedConsumerEventRepository failedConsumerEventRepository) {
        this.failedConsumerEventRepository = failedConsumerEventRepository;
    }

    @Transactional(readOnly = true)
    public List<FailedConsumerEvent> list() {
        return failedConsumerEventRepository.findAllByOrderByIdDesc();
    }

    @Transactional(readOnly = true)
    public FailedConsumerEvent get(long id) {
        return failedConsumerEventRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "실패 이벤트를 찾을 수 없습니다."));
    }

    @Transactional(readOnly = true)
    public FailedConsumerEventMetrics metrics() {
        return new FailedConsumerEventMetrics(
                failedConsumerEventRepository.countByStatus(FailedConsumerEventStatus.ISOLATED),
                failedConsumerEventRepository.countByStatusAndReprocessStatus(
                        FailedConsumerEventStatus.ISOLATED,
                        FailedConsumerReprocessStatus.NONE
                ) + failedConsumerEventRepository.countByStatusAndReprocessStatus(
                        FailedConsumerEventStatus.ISOLATED,
                        FailedConsumerReprocessStatus.FAILED
                ),
                failedConsumerEventRepository.countByReprocessStatus(FailedConsumerReprocessStatus.SUCCEEDED),
                failedConsumerEventRepository.countByReprocessStatus(FailedConsumerReprocessStatus.FAILED),
                failedConsumerEventRepository.countByStatus(FailedConsumerEventStatus.RETRYING)
        );
    }
}
