import { Link, useParams } from 'react-router-dom'
import { fetchReservation } from '../api/endpoints'
import { Banner, ErrorState, LoadingState } from '../components/Feedback'
import { useAsync } from '../hooks/useAsync'
import { formatWon } from '../utils/format'
import { formatKst } from '../utils/time'

export function CompletePage() {
  const { reservationId } = useParams()
  const id = Number(reservationId)
  const { data, error, loading, reload } = useAsync(() => fetchReservation(id), [id])

  if (loading) {
    return <LoadingState label="예매 결과를 확인하는 중입니다." />
  }
  if (error || !data) {
    return <ErrorState message={error ?? '예약을 찾을 수 없습니다.'} onRetry={() => reload().catch(() => undefined)} />
  }
  if (data.status !== 'CONFIRMED' && data.status !== 'CANCELLED') {
    return (
      <ErrorState
        message="아직 예매가 확정되지 않았습니다. 결제 결과를 다시 확인해 주세요."
        onRetry={() => reload().catch(() => undefined)}
      />
    )
  }

  return (
    <section className="stack">
      <article className="panel success-panel">
        <p className="eyebrow">예매 완료</p>
        <h1>예매가 확정되었습니다</h1>
        <p>예약 번호 {data.reservationId}</p>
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
            <dt>좌석</dt>
            <dd>
              {data.sectionName} {data.rowLabel}열 {data.seatNumber}번
            </dd>
          </div>
          <div>
            <dt>결제 금액</dt>
            <dd>{formatWon(data.priceSnapshot)}</dd>
          </div>
        </dl>
        <Banner tone="info">확정 알림은 결제 직후가 아니라 잠시 뒤에 도착할 수 있습니다. 알림 화면에서 확인해 주세요.</Banner>
        <div className="row-actions">
          <Link to={`/my/reservations/${data.reservationId}`} className="btn primary">
            내 예매 상세
          </Link>
          <Link to="/" className="btn secondary">
            홈으로
          </Link>
        </div>
      </article>
    </section>
  )
}
