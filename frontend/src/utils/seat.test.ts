import { describe, expect, it } from 'vitest'
import type { GameSeat } from '../types/api'
import { canSelectSeat, seatStatusLabel, seatVisual } from './seat'

function seat(partial: Partial<GameSeat>): GameSeat {
  return {
    seatId: 1,
    sectionCode: 'S01',
    rowLabel: 'A',
    seatNumber: 1,
    onSale: true,
    price: 15000,
    gameSeatStatus: 'AVAILABLE',
    reservable: true,
    ...partial,
  }
}

describe('seat utils', () => {
  it('allows only reservable available seats', () => {
    expect(canSelectSeat(seat({}))).toBe(true)
    expect(canSelectSeat(seat({ reservable: false, gameSeatStatus: 'HELD' }))).toBe(false)
    expect(seatVisual(seat({ gameSeatStatus: 'HELD', reservable: false }))).toBe('held')
    expect(seatStatusLabel(seat({ gameSeatStatus: 'SOLD', reservable: false }))).toBe('판매 완료')
    expect(seatVisual(seat({ onSale: false, price: null, gameSeatStatus: null, reservable: false }))).toBe('unsold')
    expect(seatVisual(seat({ gameSeatStatus: null, reservable: false }))).toBe('unavailable')
  })
})
