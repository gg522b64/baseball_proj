import { Link } from 'react-router-dom'
import { fetchReservations } from '../api/endpoints'
import { EmptyState, ErrorState, LoadingState } from '../components/Feedback'
import { useAsync } from '../hooks/useAsync'
import { formatWon } from '../utils/format'
import { refundStatusLabel, reservationStatusLabel } from '../utils/messages'
import { formatKstShort } from '../utils/time'

export function MyReservationsPage() {
  const { data, error, loading, reload } = useAsync(() => fetchReservations(), [])

  if (loading) {
    return <LoadingState label="예매 내역을 불러오는 중입니다." />
  }
  if (error) {
    return <ErrorState message={error} onRetry={() => reload().catch(() => undefined)} />
  }
  if (!data || data.length === 0) {
    return <EmptyState title="예매 내역이 없습니다" description="경기를 선택한 뒤 좌석을 선점하면 여기에 표시됩니다." />
  }

  return (
    <section>
      <div className="page-head">
        <div>
          <p className="eyebrow">내 예매</p>
          <h1>예매 내역</h1>
        </div>
      </div>
      <div className="stack">
        {data.map((item) => (
          <Link key={item.reservationId} to={`/my/reservations/${item.reservationId}`} className="panel reservation-row">
            <div>
              <strong>
                {item.homeTeamName} vs {item.awayTeamName}
              </strong>
              <p className="muted">
                {formatKstShort(item.startsAt)} · {item.stadiumName}
              </p>
              <p>
                {item.sectionName} {item.rowLabel}열 {item.seatNumber}번 · {formatWon(item.priceSnapshot)}
              </p>
            </div>
            <div className="reservation-status">
              <span className={`pill ${item.status.toLowerCase()}`}>{reservationStatusLabel(item.status)}</span>
              <small>{item.paymentStatus ? `결제 ${item.paymentStatus}` : '결제 전'}</small>
              <small>{refundStatusLabel(item.refundStatus)}</small>
            </div>
          </Link>
        ))}
      </div>
    </section>
  )
}
