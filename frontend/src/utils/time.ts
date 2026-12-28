const KST = 'Asia/Seoul'

export function formatKst(iso: string | null | undefined): string {
  if (!iso) {
    return '-'
  }
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) {
    return iso
  }
  return new Intl.DateTimeFormat('ko-KR', {
    timeZone: KST,
    year: 'numeric',
    month: 'long',
    day: 'numeric',
    weekday: 'short',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  }).format(date)
}

export function formatKstShort(iso: string | null | undefined): string {
  if (!iso) {
    return '-'
  }
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) {
    return iso
  }
  return new Intl.DateTimeFormat('ko-KR', {
    timeZone: KST,
    month: 'numeric',
    day: 'numeric',
    weekday: 'short',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  }).format(date)
}

export function remainingMs(expiresAt: string, now = Date.now()): number {
  return new Date(expiresAt).getTime() - now
}

export function formatCountdown(ms: number): string {
  const total = Math.max(0, Math.floor(ms / 1000))
  const minutes = Math.floor(total / 60)
  const seconds = total % 60
  return `${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`
}

export type SalePhase = 'upcoming' | 'onsale' | 'closed'

export function salePhase(salesStartsAt: string, startsAt: string, now = Date.now()): SalePhase {
  const sales = new Date(salesStartsAt).getTime()
  const start = new Date(startsAt).getTime()
  if (now < sales) {
    return 'upcoming'
  }
  if (now < start) {
    return 'onsale'
  }
  return 'closed'
}

export function salePhaseLabel(phase: SalePhase): string {
  if (phase === 'upcoming') {
    return '판매 예정'
  }
  if (phase === 'onsale') {
    return '판매 중'
  }
  return '판매 종료'
}
