import { Link, useParams } from 'react-router-dom'
import { fetchGame } from '../api/endpoints'
import { Banner, EmptyState, ErrorState, LoadingState } from '../components/Feedback'
import { TeamMark } from '../components/TeamMark'
import { useAsync } from '../hooks/useAsync'
import { formatWon } from '../utils/format'
import { formatKst, salePhase, salePhaseLabel } from '../utils/time'

export function GameDetailPage() {
  const { gameId } = useParams()
  const id = Number(gameId)
  const { data, error, loading, reload } = useAsync(() => fetchGame(id), [id])

  if (!Number.isFinite(id)) {
    return <ErrorState message="올바르지 않은 경기 번호입니다." />
  }
  if (loading) {
    return <LoadingState label="경기 정보를 불러오는 중입니다." />
  }
  if (error || !data) {
    return <ErrorState message={error ?? '경기를 찾을 수 없습니다.'} onRetry={() => reload().catch(() => undefined)} />
  }

  const phase = salePhase(data.salesStartsAt, data.startsAt)

  return (
    <section className="stack">
      <div className="page-head">
        <div>
          <p className="eyebrow">경기 상세</p>
          <h1>
            {data.homeTeamName} vs {data.awayTeamName}
          </h1>
        </div>
        <span className={`pill ${phase}`}>{salePhaseLabel(phase)}</span>
      </div>

      <article className="panel match-hero">
        <div className="matchup large">
          <div>
            <TeamMark name={data.homeTeamName} tone="home" />
            <strong>{data.homeTeamName}</strong>
          </div>
          <span className="vs">VS</span>
          <div>
            <TeamMark name={data.awayTeamName} tone="away" />
            <strong>{data.awayTeamName}</strong>
          </div>
        </div>
        <dl className="meta-list two">
          <div>
            <dt>경기 일시</dt>
            <dd>{formatKst(data.startsAt)}</dd>
          </div>
          <div>
            <dt>경기장</dt>
            <dd>
              {data.stadiumName} · {data.stadiumCity}
            </dd>
          </div>
          <div>
            <dt>판매 시작</dt>
            <dd>{formatKst(data.salesStartsAt)}</dd>
          </div>
        </dl>
      </article>

      {phase === 'upcoming' ? (
        <Banner tone="info">아직 판매 시작 전입니다. 판매 시작 시각 이후부터 좌석을 선점할 수 있습니다.</Banner>
      ) : null}
      {phase === 'closed' ? (
        <Banner tone="warning">경기 시작 시각이 지나 신규 선점이 종료되었습니다.</Banner>
      ) : null}

      <article className="panel">
        <h2>판매 구역</h2>
        {data.sectionPrices.length === 0 ? (
          <EmptyState title="판매 구역이 없습니다" description="이 경기에 등록된 판매 구역이 없습니다." />
        ) : (
          <>
            <p className="muted">구역 배치도에서 구역을 고른 뒤 좌석을 선택합니다.</p>
            <div className="section-grid">
              {data.sectionPrices.map((section) => (
                <div key={section.sectionId} className="section-card">
                  <strong>{section.sectionCode}</strong>
                  <span>{formatWon(section.price)}</span>
                </div>
              ))}
            </div>
            <Link to={`/games/${data.id}/seats`} className="btn primary block">
              구역 배치도에서 선택
            </Link>
          </>
        )}
      </article>
    </section>
  )
}
