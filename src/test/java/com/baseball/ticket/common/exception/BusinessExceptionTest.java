package com.baseball.ticket.common.exception;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class BusinessExceptionTest {

    @Test
    void usesDefaultMessageFromErrorCode() {
        BusinessException exception = new BusinessException(ErrorCode.INVALID_REQUEST);

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
        assertThat(exception.getMessage()).isEqualTo(ErrorCode.INVALID_REQUEST.getDefaultMessage());
    }

    @Test
    void allowsCustomMessage() {
        BusinessException exception = new BusinessException(ErrorCode.INTERNAL_ERROR, "custom");

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
        assertThat(exception.getMessage()).isEqualTo("custom");
    }
}
