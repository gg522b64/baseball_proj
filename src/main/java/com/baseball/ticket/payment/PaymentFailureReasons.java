package com.baseball.ticket.payment;

/**
 * 결제 실패 사유 저장값.
 * 카드 만료만 확정된 고정 실패 조건이다. MOCK_DECLINED는 확률 실패의 기술 표기다.
 */
public final class PaymentFailureReasons {

    public static final String CARD_EXPIRED = "CARD_EXPIRED";
    public static final String MOCK_DECLINED = "MOCK_DECLINED";

    private PaymentFailureReasons() {
    }
}
