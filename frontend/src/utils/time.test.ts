import { describe, expect, it } from 'vitest'
import { formatCountdown, salePhase } from './time'

describe('time utils', () => {
  it('formats countdown as mm:ss', () => {
    expect(formatCountdown(125000)).toBe('02:05')
    expect(formatCountdown(-10)).toBe('00:00')
  })

  it('classifies sale phase from server timestamps', () => {
    const sales = '2026-12-16T15:00:00Z'
    const start = '2026-12-24T09:30:00Z'
    expect(salePhase(sales, start, Date.parse('2026-12-16T14:59:59Z'))).toBe('upcoming')
    expect(salePhase(sales, start, Date.parse('2026-12-16T15:00:00Z'))).toBe('onsale')
    expect(salePhase(sales, start, Date.parse('2026-12-24T09:30:00Z'))).toBe('closed')
  })
})
