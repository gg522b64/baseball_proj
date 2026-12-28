import type { GameSeat } from '../types/api'

export type SeatVisual = 'available' | 'held' | 'sold' | 'unsold' | 'unavailable'

export function seatVisual(seat: GameSeat): SeatVisual {
  if (!seat.onSale || seat.gameSeatStatus == null) {
    return seat.onSale ? 'unavailable' : 'unsold'
  }
  if (seat.reservable && seat.gameSeatStatus === 'AVAILABLE') {
    return 'available'
  }
  if (seat.gameSeatStatus === 'HELD') {
    return 'held'
  }
  if (seat.gameSeatStatus === 'SOLD') {
    return 'sold'
  }
  return 'unavailable'
}

export function seatStatusLabel(seat: GameSeat): string {
  const visual = seatVisual(seat)
  if (visual === 'available') {
    return '선택 가능'
  }
  if (visual === 'held') {
    return '선점 중'
  }
  if (visual === 'sold') {
    return '판매 완료'
  }
  if (visual === 'unsold') {
    return '판매 대상 아님'
  }
  return '예매 불가'
}

export function canSelectSeat(seat: GameSeat): boolean {
  return seat.reservable && seat.gameSeatStatus === 'AVAILABLE' && seat.onSale
}

export function groupSeatsByRow(seats: GameSeat[]): Array<{ rowLabel: string; seats: GameSeat[] }> {
  const rows = new Map<string, GameSeat[]>()
  for (const seat of seats) {
    const list = rows.get(seat.rowLabel) ?? []
    list.push(seat)
    rows.set(seat.rowLabel, list)
  }
  return [...rows.entries()]
    .sort(([a], [b]) => a.localeCompare(b, 'en'))
    .map(([rowLabel, rowSeats]) => ({
      rowLabel,
      seats: [...rowSeats].sort((a, b) => a.seatNumber - b.seatNumber),
    }))
}
