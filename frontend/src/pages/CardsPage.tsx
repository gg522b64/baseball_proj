import { useState, type FormEvent } from 'react'
import { ApiError } from '../api/client'
import { fetchCards, registerCard } from '../api/endpoints'
import { Banner, EmptyState, ErrorState, LoadingState } from '../components/Feedback'
import { useAsync } from '../hooks/useAsync'
import type { CardBrand } from '../types/api'
import { formatKst } from '../utils/time'

export function CardsPage() {
  const { data, error, loading, reload } = useAsync(() => fetchCards(), [])
  const [alias, setAlias] = useState('')
  const [cardNumber, setCardNumber] = useState('')
  const [expiresOn, setExpiresOn] = useState('')
  const [brand, setBrand] = useState<CardBrand>('VISA')
  const [formError, setFormError] = useState<string | null>(null)
  const [success, setSuccess] = useState<string | null>(null)
  const [saving, setSaving] = useState(false)

  async function onSubmit(event: FormEvent) {
    event.preventDefault()
    setSaving(true)
    setFormError(null)
    setSuccess(null)
    try {
      await registerCard({ alias, cardNumber, expiresOn, brand })
      setAlias('')
      setCardNumber('')
      setExpiresOn('')
      setBrand('VISA')
      setSuccess('테스트 카드를 등록했습니다. 전체 카드번호는 저장하지 않습니다.')
      await reload()
    } catch (err) {
      setCardNumber('')
      setFormError(err instanceof ApiError ? err.message : '카드를 등록하지 못했습니다.')
    } finally {
      setSaving(false)
    }
  }

  return (
    <section className="stack">
      <div className="page-head">
        <div>
          <p className="eyebrow">Mock 결제</p>
          <h1>테스트 카드</h1>
        </div>
      </div>
      <article className="panel">
        <h2>카드 등록</h2>
        <p className="muted">실제 카드 결제가 아닙니다. 등록 후 서버는 마지막 4자리만 보관합니다.</p>
        {formError ? <Banner tone="danger">{formError}</Banner> : null}
        {success ? <Banner tone="success">{success}</Banner> : null}
        <form className="form" onSubmit={onSubmit}>
          <label>
            카드 별칭
            <input value={alias} onChange={(e) => setAlias(e.target.value)} required maxLength={100} />
          </label>
          <label>
            테스트 카드번호 16자리
            <input
              inputMode="numeric"
              value={cardNumber}
              onChange={(e) => setCardNumber(e.target.value.replace(/\D/g, '').slice(0, 16))}
              required
              minLength={16}
              maxLength={16}
              autoComplete="off"
            />
          </label>
          <label>
            유효기간
            <input type="date" value={expiresOn} onChange={(e) => setExpiresOn(e.target.value)} required />
          </label>
          <label>
            브랜드
            <select value={brand} onChange={(e) => setBrand(e.target.value as CardBrand)}>
              <option value="VISA">VISA</option>
              <option value="MASTERCARD">MASTERCARD</option>
            </select>
          </label>
          <button type="submit" className="btn primary" disabled={saving}>
            {saving ? '등록 중...' : '카드 등록'}
          </button>
        </form>
      </article>
      {loading ? <LoadingState label="카드 목록을 불러오는 중입니다." /> : null}
      {error ? <ErrorState message={error} onRetry={() => reload().catch(() => undefined)} /> : null}
      {!loading && !error && data && data.length === 0 ? (
        <EmptyState title="등록된 카드가 없습니다" description="결제 전에 테스트 카드를 등록해 주세요." />
      ) : null}
      {data && data.length > 0 ? (
        <div className="card-list">
          {data.map((card) => (
            <article key={card.id} className="panel">
              <strong>{card.alias}</strong>
              <p>
                {card.brand} · **** {card.numberLast4}
              </p>
              <p className="muted">
                유효기간 {card.expiresOn} · 등록 {formatKst(card.createdAt)}
              </p>
            </article>
          ))}
        </div>
      ) : null}
    </section>
  )
}
