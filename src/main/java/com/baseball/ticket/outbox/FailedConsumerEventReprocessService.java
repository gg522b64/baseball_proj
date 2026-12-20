package com.baseball.ticket.outbox;

import com.baseball.ticket.common.exception.BusinessException;
import com.baseball.ticket.common.exception.ErrorCode;

import org.springframework.stereotype.Service;

/**
 * 격리된 이벤트를 기존 Consumer 업무 로직으로 재처리한다.
 * 성공해도 실패 기록은 삭제하지 않는다.
 */
@Service
public class FailedConsumerEventReprocessService {

    private final FailedConsumerEventReprocessExecutor executor;

    public FailedConsumerEventReprocessService(FailedConsumerEventReprocessExecutor executor) {
        this.executor = executor;
    }

    public FailedConsumerEvent replacePayload(long id, String payload) {
        return executor.replacePayload(id, payload);
    }

    public FailedConsumerEvent reprocess(long id) {
        try {
            return executor.reprocessInTransaction(id);
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            executor.markFailed(id, ex);
            throw new BusinessException(ErrorCode.INVALID_REQUEST, "격리 이벤트 재처리에 실패했습니다.");
        }
    }
}
