package com.baseball.ticket.common.exception;

import org.springframework.http.HttpStatus;

public enum ErrorCode {

    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "요청이 올바르지 않습니다."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "인증이 필요합니다."),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "이메일 또는 비밀번호가 올바르지 않습니다."),
    INVALID_TOKEN(HttpStatus.UNAUTHORIZED, "INVALID_TOKEN", "유효하지 않은 인증 토큰입니다."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "FORBIDDEN", "접근 권한이 없습니다."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "NOT_FOUND", "요청한 리소스를 찾을 수 없습니다."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "지원하지 않는 HTTP 메서드입니다."),
    DUPLICATE_EMAIL(HttpStatus.CONFLICT, "DUPLICATE_EMAIL", "이미 사용 중인 이메일입니다."),
    DUPLICATE_TEAM(HttpStatus.CONFLICT, "DUPLICATE_TEAM", "이미 사용 중인 구단명입니다."),
    DUPLICATE_STADIUM(HttpStatus.CONFLICT, "DUPLICATE_STADIUM", "같은 이름과 도시의 경기장이 이미 있습니다."),
    DUPLICATE_SECTION(HttpStatus.CONFLICT, "DUPLICATE_SECTION", "같은 경기장에 동일한 구역 코드가 이미 있습니다."),
    HOME_STADIUM_CHANGE_BLOCKED(HttpStatus.CONFLICT, "HOME_STADIUM_CHANGE_BLOCKED", "미래 홈경기가 있어 홈경기장을 변경할 수 없습니다."),
    SEAT_LIMIT_EXCEEDED(HttpStatus.BAD_REQUEST, "SEAT_LIMIT_EXCEEDED", "한 요청의 좌석 수는 100석을 초과할 수 없습니다."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "서버 내부 오류가 발생했습니다.");

    private final HttpStatus status;
    private final String code;
    private final String defaultMessage;

    ErrorCode(HttpStatus status, String code, String defaultMessage) {
        this.status = status;
        this.code = code;
        this.defaultMessage = defaultMessage;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public String getDefaultMessage() {
        return defaultMessage;
    }
}
