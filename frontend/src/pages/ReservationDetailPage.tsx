import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { ApiError } from '../api/client'
import { cancelReservation, fetchReservation } from '../api/endpoints'
import { Banner, ErrorState, LoadingState } from '../components/Feedback'
import { Modal } from '../components/Modal'
import type { ReservationQuery } from '../types/api'
import { formatWon } from '../utils/format'
import { cancellationScope, getOrCreateIdempotencyKey } from '../utils/idempotency'
import { refundStatusLabel, reservationStatusLabel } from '../utils/messages'
import { formatCountdown, formatKst, remainingMs } from '../utils/time'

export function ReservationDetailPage() {
  const { reservationId } = useParams()
  const id = Number(reservationId)
  const [data, setData] = useState<ReservationQuery | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [loading, setLoading] = useState(true)
  const [confirmOpen, setConfirmOpen] = useState(false)
  const [cancelError, setCancelError] = useState<string | null>(null)
  const [cancelling, setCancelling] = useState(false)
  const [now, setNow] = useState(Date.now())

  async function load() {
    const result = await fetchReservation(id)
    setData(result)
    return result
  }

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
    load()
      .catch((err) => setError(err instanceof ApiError ? err.message : '예약을 불러오지 못했습니다.'))
      .finally(() => setLoading(false))
  }, [id])

  useEffect(() => {
    if (data?.refundStatus !== 'REQUESTED') {
      return
    }
    const timer = window.setInterval(() => {
      load().catch(() => undefined)
    }, 3000)
    return () => window.clearInterval(timer)
  }, [data?.refundStatus, id])

  async function onCancel() {
    if (!data || cancelling) {
      return
    }
    setCancelling(true)
    setCancelError(null)
    const key = getOrCreateIdempotencyKey(cancellationScope(data.reservationId))
    try {
      await cancelReservation(data.reservationId, key)
      await load()
      setConfirmOpen(false)
    } catch (err) {
      if (err instanceof ApiError && err.network) {
        setCancelError('취소 결과를 확인하지 못했습니다. 같은 요청으로 다시 시도해 주세요.')
      } else if (err instanceof ApiError) {
        setCancelError(err.message)
        await load().catch(() => undefined)
      } else {
        setCancelError('취소 요청을 처리하지 못했습니다.')
      }
    } finally {
      setCancelling(false)
    }
  }

  if (loading) {
    return <LoadingState label="예약 상세를 불러오는 중입니다." />
  }
  if (error || !data) {
    return <ErrorState message={error ?? '예약을 찾을 수 없습니다.'} />
  }

  const holdRemain = remainingMs(data.holdExpiresAt, now)

  return (
    <section className="stack">
      <div className="page-head">
        <div>
          <p className="eyebrow">예약 상세</p>
          <h1>예약 {data.reservationId}</h1>
        </div>
        <span className={`pill ${data.status.toLowerCase()}`}>{reservationStatusLabel(data.status)}</span>
      </div>

      {data.status === 'HELD' ? (
        <Banner tone="info">
          {`선점 만료 ${formatKst(data.holdExpiresAt)} · 안내 남은 시간 ${formatCountdown(holdRemain)}. 만료 여부는 서버가 판단합니다.`}
        </Banner>
      ) : null}
      {data.refundStatus === 'REQUESTED' ? (
        <Banner tone="warning">취소는 완료되었고 좌석은 반환되었습니다. 환불은 아직 요청 상태이며, 완료되면 자동으로 갱신됩니다.</Banner>
      ) : null}
      {data.refundStatus === 'COMPLETED' ? (
        <Banner tone="success">{`환불이 완료되었습니다. 완료 시각 ${formatKst(data.refundCompletedAt)}`}</Banner>
      ) : null}

      <article className="panel">
        <dl className="meta-list two">
          <div>
            <dt>경기</dt>
            <dd>
              {data.homeTeamName} vs {data.awayTeamName}
            </dd>
          </div>
          <div>
            <dt>일시</dt>
            <dd>{formatKst(data.startsAt)}</dd>
          </div>
          <div>
            <dt>경기장</dt>
            <dd>
              {data.stadiumName} · {data.stadiumCity}
            </dd>
          </div>
          <div>
            <dt>좌석</dt>
            <dd>
              {data.sectionName} ({data.sectionCode}) {data.rowLabel}열 {data.seatNumber}번
            </dd>
          </div>
          <div>
            <dt>금액</dt>
            <dd>{formatWon(data.priceSnapshot)}</dd>
          </div>
          <div>
            <dt>좌석 상태</dt>
            <dd>{data.gameSeatStatus}</dd>
          </div>
          <div>
            <dt>결제 상태</dt>
            <dd>{data.paymentStatus ?? '결제 전'}</dd>
          </div>
          <div>
            <dt>환불 상태</dt>
            <dd>{refundStatusLabel(data.refundStatus)}</dd>
          </div>
          <div>
            <dt>취소 가능</dt>
            <dd>{data.cancellable ? '가능' : '불가'}</dd>
          </div>
        </dl>
      </article>

      <div className="row-actions">
        {data.status === 'HELD' ? (
          <Link to={`/reservations/${data.reservationId}/payment`} className="btn primary">
            결제 계속하기
          </Link>
        ) : null}
        {data.cancellable ? (
          <button type="button" className="btn danger" onClick={() => setConfirmOpen(true)}>
            예매 취소
          </button>
        ) : null}
        <Link to="/my/reservations" className="btn secondary">
          목록으로
        </Link>
      </div>

      {confirmOpen ? (
        <Modal title="예매를 취소할까요?" onClose={() => !cancelling && setConfirmOpen(false)}>
          <p>취소하면 좌석은 바로 반환되고, 환불은 잠시 후 완료 상태로 바뀝니다.</p>
          {cancelError ? <Banner tone="danger">{cancelError}</Banner> : null}
          <div className="row-actions">
            <button type="button" className="btn secondary" disabled={cancelling} onClick={() => setConfirmOpen(false)}>
              닫기
            </button>
            <button type="button" className="btn danger" disabled={cancelling} onClick={onCancel}>
              {cancelling ? '취소 처리 중...' : '취소 확인'}
            </button>
          </div>
        </Modal>
      ) : null}
    </section>
  )
}
