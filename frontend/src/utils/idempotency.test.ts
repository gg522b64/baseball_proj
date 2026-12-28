import { beforeEach, describe, expect, it } from 'vitest'
import { getOrCreateIdempotencyKey, paymentScope } from './idempotency'

describe('idempotency key', () => {
  beforeEach(() => {
    sessionStorage.clear()
  })

  it('reuses the same key for the same payment scope', () => {
    const first = getOrCreateIdempotencyKey(paymentScope(10))
    const second = getOrCreateIdempotencyKey(paymentScope(10))
    expect(second).toBe(first)
    expect(getOrCreateIdempotencyKey(paymentScope(11))).not.toBe(first)
  })
})
