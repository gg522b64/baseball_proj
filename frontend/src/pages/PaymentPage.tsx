import { useEffect, useMemo, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { ApiError } from '../api/client'
import { fetchCards, fetchReservation, payReservation } from '../api/endpoints'
import { Banner, EmptyState, ErrorState, LoadingState } from '../components/Feedback'
import type { CardResponse, PaymentResponse, ReservationQuery } from '../types/api'
import { formatWon } from '../utils/format'
import { getOrCreateIdempotencyKey, paymentScope } from '../utils/idempotency'
import { paymentFailureLabel } from '../utils/messages'
import { formatCountdown, formatKst, remainingMs } from '../utils/time'

export function PaymentPage() {
  const { reservationId } = useParams()
  const id = Number(reservationId)
  const navigate = useNavigate()
  const [reservation, setReservation] = useState<ReservationQuery | null>(null)
  const [cards, setCards] = useState<CardResponse[]>([])
  const [cardId, setCardId] = useState<number | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)
  const [payError, setPayError] = useState<string | null>(null)
  const [uncertain, setUncertain] = useState(false)
  const [paying, setPaying] = useState(false)
  const [failed, setFailed] = useState<PaymentResponse | null>(null)
  const [now, setNow] = useState(Date.now())

  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), 1000)
    return () => window.clearInterval(timer)
  }, [])

  useEffect(() => {
    if (!Number.isFinite(id)) {
      setError('올바르지 않은 예약 번호입니다.')
      setLoading(false)
      return
    }
    fetchReservation(id)
      .then(async (reservationResult) => {
        setReservation(reservationResult)
        const cardResult = await fetchCards()
        setCards(cardResult)
        setCardId(cardResult[0]?.id ?? null)
        if (reservationResult.status === 'CONFIRMED') {
          navigate(`/reservations/${id}/complete`, { replace: true })
        }
      })
      .catch((err) => setError(err instanceof ApiError ? err.message : '예약 정보를 불러오지 못했습니다.'))
      .finally(() => setLoading(false))
  }, [id, navigate])

  const remain = reservation ? remainingMs(reservation.holdExpiresAt, now) : 0
  const countdown = useMemo(() => formatCountdown(remain), [remain])

  async function onPay() {
    if (!reservation || cardId == null || paying) {
      return
    }
    setPaying(true)
    setPayError(null)
    setUncertain(false)
    const key = getOrCreateIdempotencyKey(paymentScope(reservation.reservationId))
    try {
      const result = await payReservation(reservation.reservationId, { cardId }, key)
      if (result.paymentStatus === 'SUCCEEDED') {
        navigate(`/reservations/${reservation.reservationId}/complete`)
        return
      }
      setFailed(result)
    } catch (err) {
      if (err instanceof ApiError && err.network) {
        setUncertain(true)
        setPayError('결제 결과를 확인하지 못했습니다. 같은 요청으로 다시 확인해 주세요. 새 결제를 만들지 않습니다.')
      } else if (err instanceof ApiError) {
        setPayError(err.message)
        const refreshed = await fetchReservation(reservation.reservationId).catch(() => null)
        if (refreshed) {
          setReservation(refreshed)
        }
      } else {
        setPayError('결제 요청을 처리하지 못했습니다.')
      }
    } finally {
      setPaying(false)
    }
  }

  if (loading) {
    return <LoadingState label="결제 정보를 불러오는 중입니다." />
  }
  if (error || !reservation) {
    return <ErrorState message={error ?? '예약을 찾을 수 없습니다.'} />
  }

  return (
    <section className="booking-shell">
      <div className="booking-top">
        <div>
          <p className="eyebrow">결제</p>
          <h1>
            {reservation.homeTeamName} vs {reservation.awayTeamName}
          </h1>
          <p className="muted">
            {reservation.stadiumName} · {formatKst(reservation.startsAt)}
          </p>
        </div>
        <div>
          <p className="muted">남은 선점 시간</p>
          <p className="countdown">{countdown}</p>
        </div>
      </div>

      {remain <= 0 && reservation.status === 'HELD' ? (
        <Banner tone="warning">안내 시간이 지났습니다. 결제 요청 후 서버가 만료로 응답할 수 있습니다.</Banner>
      ) : null}
      {payError ? <Banner tone={uncertain ? 'warning' : 'danger'}>{payError}</Banner> : null}
      {failed ? (
        <Banner tone="danger">
          {`${paymentFailureLabel(failed.failureReason)} 이 좌석은 다시 판매 가능 상태가 되므로 좌석을 새로 선점해 주세요.`}
        </Banner>
      ) : null}
      {reservation.status !== 'HELD' ? (
        <Banner tone="warning">현재 예약 상태는 선점 중이 아닙니다. 내 예매에서 최신 상태를 확인해 주세요.</Banner>
      ) : null}

      <div className="booking-layout">
        <div className="booking-stage">
          <p className="muted">선택한 좌석을 확인한 뒤 오른쪽에서 결제를 진행해 주세요.</p>
          <article className="panel">
            <h2>선택한 좌석</h2>
            <dl className="meta-list two">
              <div>
                <dt>경기</dt>
                <dd>
                  {reservation.homeTeamName} vs {reservation.awayTeamName}
                </dd>
              </div>
              <div>
                <dt>경기장</dt>
                <dd>{reservation.stadiumName}</dd>
              </div>
              <div>
                <dt>좌석</dt>
                <dd>
                  {reservation.sectionName} ({reservation.sectionCode}) {reservation.rowLabel}열 {reservation.seatNumber}번
                </dd>
              </div>
              <div>
                <dt>선점 만료</dt>
                <dd>{formatKst(reservation.holdExpiresAt)}</dd>
              </div>
            </dl>
          </article>
        </div>

        <aside className="booking-side">
          <h2>결제 정보</h2>
          <ol className="booking-steps">
            <li>구역 배치도에서 구역 선택</li>
            <li>해당 구역 좌석 선택</li>
            <li className="active">결제</li>
          </ol>
          <div className="side-seat">
            <strong>
              {reservation.sectionCode} {reservation.rowLabel}열 {reservation.seatNumber}번
            </strong>
            <span>1매</span>
          </div>
          <dl className="meta-list">
            <div>
              <dt>결제 금액</dt>
              <dd>{formatWon(reservation.priceSnapshot)}</dd>
            </div>
          </dl>

          <h2>테스트 카드</h2>
          {cards.length === 0 ? (
            <EmptyState title="등록된 카드가 없습니다" description="결제 전에 테스트 카드를 등록해 주세요." />
          ) : (
            <div className="choice-list">
              {cards.map((card) => (
                <label key={card.id} className={`choice ${cardId === card.id ? 'active' : ''}`}>
                  <input
                    type="radio"
                    name="card"
                    checked={cardId === card.id}
                    onChange={() => setCardId(card.id)}
                  />
                  <span>
                    {card.alias} · {card.brand} · **** {card.numberLast4}
                  </span>
                </label>
              ))}
            </div>
          )}
          <Link to="/cards" className="btn secondary block">
            카드 등록
          </Link>
          <button
            type="button"
            className="btn primary block"
            disabled={paying || cardId == null || reservation.status !== 'HELD'}
            onClick={onPay}
          >
            {paying ? '결제 처리 중...' : uncertain ? '같은 요청으로 결과 확인' : '예매하기'}
          </button>
          {failed ? (
            <Link to={`/games/${reservation.gameId}/seats`} className="btn secondary block">
              좌석 다시 선택
            </Link>
          ) : null}
        </aside>
      </div>
    </section>
  )
}
