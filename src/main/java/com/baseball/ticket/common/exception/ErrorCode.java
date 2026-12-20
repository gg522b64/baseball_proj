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
    GAME_TEAMS_MUST_DIFFER(HttpStatus.BAD_REQUEST, "GAME_TEAMS_MUST_DIFFER", "홈팀과 원정팀은 달라야 합니다."),
    HOME_STADIUM_MISMATCH(HttpStatus.BAD_REQUEST, "HOME_STADIUM_MISMATCH", "홈팀의 현재 홈경기장에서만 경기를 등록할 수 있습니다."),
    GAME_START_NOT_FUTURE(HttpStatus.BAD_REQUEST, "GAME_START_NOT_FUTURE", "경기 시작 시각은 등록 시점보다 미래여야 합니다."),
    GAME_REGISTRATION_CLOSED(HttpStatus.CONFLICT, "GAME_REGISTRATION_CLOSED", "판매 시작 시각과 같거나 이후에는 경기를 등록할 수 없습니다."),
    DUPLICATE_GAME(HttpStatus.CONFLICT, "DUPLICATE_GAME", "같은 경기장과 시작 시각의 경기가 이미 있습니다."),
    HOLD_WINDOW_CLOSED(HttpStatus.CONFLICT, "HOLD_WINDOW_CLOSED", "판매 시작 전이거나 경기 시작 이후에는 좌석을 선점할 수 없습니다."),
    SEAT_NOT_ON_SALE(HttpStatus.CONFLICT, "SEAT_NOT_ON_SALE", "판매 대상이 아닌 좌석은 선점할 수 없습니다."),
    SEAT_NOT_AVAILABLE(HttpStatus.CONFLICT, "SEAT_NOT_AVAILABLE", "이미 선점되었거나 판매된 좌석입니다."),
    ACTIVE_HOLD_EXISTS(HttpStatus.CONFLICT, "ACTIVE_HOLD_EXISTS", "같은 경기에 유효한 선점이 이미 있습니다."),
    CONFIRMED_RESERVATION_EXISTS(HttpStatus.CONFLICT, "CONFIRMED_RESERVATION_EXISTS", "같은 경기에 확정 예매가 있어 선점할 수 없습니다."),
    CARD_EXPIRED(HttpStatus.BAD_REQUEST, "CARD_EXPIRED", "만료된 카드는 등록할 수 없습니다."),
    HOLD_EXPIRED(HttpStatus.CONFLICT, "HOLD_EXPIRED", "선점이 만료되어 결제할 수 없습니다."),
    RESERVATION_NOT_PAYABLE(HttpStatus.CONFLICT, "RESERVATION_NOT_PAYABLE", "결제할 수 있는 선점 상태가 아닙니다."),
    IDEMPOTENCY_KEY_MISMATCH(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_MISMATCH", "같은 멱등 키로 다른 요청을 처리할 수 없습니다."),
    IDEMPOTENCY_IN_PROGRESS(HttpStatus.CONFLICT, "IDEMPOTENCY_IN_PROGRESS", "같은 멱등 키 요청이 처리 중입니다."),
    RESERVATION_NOT_CANCELLABLE(HttpStatus.CONFLICT, "RESERVATION_NOT_CANCELLABLE", "취소할 수 있는 확정 예매가 아닙니다."),
    CANCELLATION_CLOSED(HttpStatus.CONFLICT, "CANCELLATION_CLOSED", "취소 마감 시각이 지나 예매를 취소할 수 없습니다."),
    PAYMENT_NOT_SUCCEEDED(HttpStatus.CONFLICT, "PAYMENT_NOT_SUCCEEDED", "성공한 결제가 없어 환불을 요청할 수 없습니다."),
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
