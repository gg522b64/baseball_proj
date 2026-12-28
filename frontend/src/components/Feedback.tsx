export function LoadingState({ label = '불러오는 중입니다.' }: { label?: string }) {
  return (
    <div className="state-card" role="status">
      <div className="skeleton-line" />
      <div className="skeleton-line short" />
      <p>{label}</p>
    </div>
  )
}

export function EmptyState({ title, description }: { title: string; description: string }) {
  return (
    <div className="state-card">
      <h2>{title}</h2>
      <p>{description}</p>
    </div>
  )
}

export function ErrorState({ message, onRetry }: { message: string; onRetry?: () => void }) {
  return (
    <div className="state-card error" role="alert">
      <h2>요청을 완료하지 못했습니다</h2>
      <p>{message}</p>
      {onRetry ? (
        <button type="button" className="btn secondary" onClick={onRetry}>
          다시 시도
        </button>
      ) : null}
    </div>
  )
}

export function Banner({
  tone,
  children,
}: {
  tone: 'info' | 'success' | 'warning' | 'danger'
  children: string
}) {
  return (
    <div className={`banner ${tone}`} role="status">
      {children}
    </div>
  )
}
