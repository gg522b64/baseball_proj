const PREFIX = 'ticket.idempotency.'

export function getOrCreateIdempotencyKey(scope: string): string {
  const storageKey = PREFIX + scope
  const existing = sessionStorage.getItem(storageKey)
  if (existing) {
    return existing
  }
  const created = crypto.randomUUID()
  sessionStorage.setItem(storageKey, created)
  return created
}

export function paymentScope(reservationId: number): string {
  return `payment:${reservationId}`
}

export function cancellationScope(reservationId: number): string {
  return `cancel:${reservationId}`
}
