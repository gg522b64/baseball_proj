import { useState } from 'react'
import { fetchNotifications } from '../api/endpoints'
import { Banner, EmptyState, ErrorState, LoadingState } from '../components/Feedback'
import { useAsync } from '../hooks/useAsync'
import { formatKst } from '../utils/time'

export function NotificationsPage() {
  const [page, setPage] = useState(0)
  const { data, error, loading, reload } = useAsync(() => fetchNotifications(page, 10), [page])

  if (loading) {
    return <LoadingState label="알림을 불러오는 중입니다." />
  }
  if (error) {
    return <ErrorState message={error} onRetry={() => reload().catch(() => undefined)} />
  }

  return (
    <section className="stack">
      <div className="page-head">
        <div>
          <p className="eyebrow">알림</p>
          <h1>내 알림</h1>
        </div>
        <button type="button" className="btn secondary" onClick={() => reload().catch(() => undefined)}>
          새로고침
        </button>
      </div>
      <Banner tone="info">예매 확정 알림은 결제 직후가 아니라 잠시 뒤에 도착할 수 있습니다.</Banner>
      {!data || data.content.length === 0 ? (
        <EmptyState title="알림이 없습니다" description="예매가 확정되면 잠시 후 알림이 표시됩니다." />
      ) : (
        <div className="stack">
          {data.content.map((item) => (
            <article key={item.id} className="panel">
              <strong>{item.message}</strong>
              <p className="muted">{formatKst(item.createdAt)}</p>
            </article>
          ))}
        </div>
      )}
      {data && data.totalPages > 1 ? (
        <div className="row-actions">
          <button type="button" className="btn secondary" disabled={page <= 0} onClick={() => setPage((value) => value - 1)}>
            이전
          </button>
          <span>
            {page + 1} / {data.totalPages}
          </span>
          <button
            type="button"
            className="btn secondary"
            disabled={page + 1 >= data.totalPages}
            onClick={() => setPage((value) => value + 1)}
          >
            다음
          </button>
        </div>
      ) : null}
    </section>
  )
}
