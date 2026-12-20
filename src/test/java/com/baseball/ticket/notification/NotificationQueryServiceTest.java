package com.baseball.ticket.notification;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class NotificationQueryServiceTest {

    @Test
    void normalizesPageSize() {
        assertThat(NotificationQueryService.resolveSize(null)).isEqualTo(10);
        assertThat(NotificationQueryService.resolveSize(0)).isEqualTo(10);
        assertThat(NotificationQueryService.resolveSize(-3)).isEqualTo(10);
        assertThat(NotificationQueryService.resolveSize(10)).isEqualTo(10);
        assertThat(NotificationQueryService.resolveSize(101)).isEqualTo(100);
    }
}
