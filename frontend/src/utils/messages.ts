const CODE_MESSAGES: Record<string, string> = {
  UNAUTHORIZED: '로그인이 필요합니다.',
  INVALID_TOKEN: '로그인이 만료되었습니다. 다시 로그인해 주세요.',
  INVALID_CREDENTIALS: '이메일 또는 비밀번호가 올바르지 않습니다.',
  FORBIDDEN: '이 작업을 수행할 권한이 없습니다.',
  NOT_FOUND: '요청한 정보를 찾을 수 없습니다.',
  DUPLICATE_EMAIL: '이미 사용 중인 이메일입니다.',
  HOLD_WINDOW_CLOSED: '지금은 좌석을 선점할 수 있는 판매 시간이 아닙니다.',
  SEAT_NOT_ON_SALE: '판매 대상이 아닌 좌석입니다.',
  SEAT_NOT_AVAILABLE: '다른 사용자가 먼저 선점했거나 이미 판매된 좌석입니다.',
  ACTIVE_HOLD_EXISTS: '같은 경기에 유효한 선점이 이미 있습니다. 내 예매에서 이어서 결제해 주세요.',
  CONFIRMED_RESERVATION_EXISTS: '같은 경기에 확정된 예매가 있어 추가로 선점할 수 없습니다.',
  CARD_EXPIRED: '만료된 카드는 등록할 수 없습니다.',
  HOLD_EXPIRED: '선점 시간이 만료되어 결제할 수 없습니다. 좌석을 다시 선택해 주세요.',
  RESERVATION_NOT_PAYABLE: '지금은 결제할 수 있는 예약 상태가 아닙니다.',
  IDEMPOTENCY_KEY_MISMATCH: '같은 요청 키로 다른 내용의 요청을 보낼 수 없습니다.',
  IDEMPOTENCY_IN_PROGRESS: '같은 요청이 처리 중입니다. 잠시 후 같은 요청으로 다시 확인해 주세요.',
  RESERVATION_NOT_CANCELLABLE: '취소할 수 있는 확정 예매가 아닙니다.',
  CANCELLATION_CLOSED: '취소 마감 시각이 지나 예매를 취소할 수 없습니다.',
  PAYMENT_NOT_SUCCEEDED: '성공한 결제가 없어 취소할 수 없습니다.',
  INVALID_REQUEST: '요청 내용을 다시 확인해 주세요.',
  INTERNAL_ERROR: '서버에서 오류가 발생했습니다. 잠시 후 다시 시도해 주세요.',
}

export function messageForCode(code: string | undefined, fallback?: string): string {
  if (code && CODE_MESSAGES[code]) {
    return CODE_MESSAGES[code]
  }
  return fallback || '요청을 처리하지 못했습니다.'
}

export function paymentFailureLabel(reason: string | null | undefined): string {
  if (reason === 'CARD_EXPIRED') {
    return '카드 유효기간이 만료되어 결제에 실패했습니다.'
  }
  if (reason === 'MOCK_DECLINED') {
    return '테스트 결제가 거절되었습니다.'
  }
  if (!reason) {
    return '결제에 실패했습니다.'
  }
  return `결제에 실패했습니다. (${reason})`
}

export function reservationStatusLabel(status: string): string {
  switch (status) {
    case 'HELD':
      return '선점 중'
    case 'EXPIRED':
      return '선점 만료'
    case 'PAYMENT_FAILED':
      return '결제 실패'
    case 'CONFIRMED':
      return '예매 확정'
    case 'CANCELLED':
      return '예매 취소'
    default:
      return status
  }
}

export function refundStatusLabel(status: string | null): string {
  if (status === 'REQUESTED') {
    return '환불 요청됨'
  }
  if (status === 'COMPLETED') {
    return '환불 완료'
  }
  return '환불 없음'
}
