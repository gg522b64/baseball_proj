package com.baseball.ticket.notification;

import com.baseball.ticket.common.exception.BusinessException;
import com.baseball.ticket.common.exception.ErrorCode;
import com.baseball.ticket.notification.dto.NotificationPageResponse;
import com.baseball.ticket.notification.dto.NotificationResponse;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationQueryService {

    static final int DEFAULT_SIZE = 10;
    static final int MAX_SIZE = 100;

    private final NotificationRepository notificationRepository;

    public NotificationQueryService(NotificationRepository notificationRepository) {
        this.notificationRepository = notificationRepository;
    }

    @Transactional(readOnly = true)
    public NotificationPageResponse listMine(Long userId, Integer page, Integer size) {
        int resolvedPage = page == null ? 0 : page;
        if (resolvedPage < 0) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, "페이지 번호는 0 이상이어야 합니다.");
        }
        int resolvedSize = resolveSize(size);
        Page<Notification> result = notificationRepository.findAllByUserIdOrderByCreatedAtDescIdDesc(
                userId,
                PageRequest.of(resolvedPage, resolvedSize)
        );
        return new NotificationPageResponse(
                result.getContent().stream().map(NotificationResponse::from).toList(),
                resolvedPage,
                resolvedSize,
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    static int resolveSize(Integer size) {
        if (size == null || size <= 0) {
            return DEFAULT_SIZE;
        }
        return Math.min(size, MAX_SIZE);
    }
}
