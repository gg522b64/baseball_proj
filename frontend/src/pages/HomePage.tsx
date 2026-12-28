import { Link, useSearchParams } from 'react-router-dom'
import { fetchGames } from '../api/endpoints'
import { EmptyState, ErrorState, LoadingState } from '../components/Feedback'
import { useAsync } from '../hooks/useAsync'
import { matchesGameQuery } from '../utils/gameSearch'
import { formatKst, formatKstShort, salePhase, salePhaseLabel } from '../utils/time'

export function HomePage() {
  const [params] = useSearchParams()
  const query = params.get('q') ?? ''
  const { data, error, loading, reload } = useAsync(() => fetchGames(), [])

  if (loading) {
    return (
      <div className="home-section">
        <LoadingState label="경기 목록을 불러오는 중입니다." />
      </div>
    )
  }
  if (error) {
    return (
      <div className="home-section">
        <ErrorState message={error} onRetry={() => reload().catch(() => undefined)} />
      </div>
    )
  }

  const games = (data ?? []).filter((game) => matchesGameQuery(game, query))
  const featured = games.find((game) => salePhase(game.salesStartsAt, game.startsAt) === 'onsale') ?? games[0]

  if (!data || data.length === 0) {
    return (
      <div className="home-section">
        <EmptyState
          title="등록된 경기가 없습니다"
          description="현재 조회할 수 있는 경기가 없습니다. 데모 데이터가 준비되면 이 목록에 표시됩니다."
        />
      </div>
    )
  }

  return (
    <section>
      {featured ? (
        <div className="home-hero">
          <div className="home-hero-inner">
            <p className="eyebrow">{salePhaseLabel(salePhase(featured.salesStartsAt, featured.startsAt))}</p>
            <h1>
              {featured.homeTeamName} vs {featured.awayTeamName}
            </h1>
            <p>
              {featured.stadiumName} · {formatKst(featured.startsAt)}
            </p>
            <div className="home-hero-actions">
              <Link to={`/games/${featured.id}/seats`} className="btn primary">
                좌석 선택 · 예매하기
              </Link>
              <Link to="/games" className="btn ghost">
                전체 경기 보기
              </Link>
            </div>
          </div>
        </div>
      ) : null}

      <div className="home-section">
        <div className="home-section-head">
          <div>
            <p className="eyebrow">티켓오픈</p>
            <h2>{query ? `"${query}" 검색 결과` : '예매 가능한 경기'}</h2>
          </div>
          <Link to="/games" className="muted">
            전체보기
          </Link>
        </div>
        {games.length === 0 ? (
          <EmptyState title="검색 결과가 없습니다" description="다른 팀명이나 구장명으로 다시 검색해 주세요." />
        ) : (
          <div className="poster-row">
            {games.map((game) => {
              const phase = salePhase(game.salesStartsAt, game.startsAt)
              return (
                <Link key={game.id} to={`/games/${game.id}/seats`} className="poster-card">
                  <div className="poster-thumb">
                    <small>{salePhaseLabel(phase)}</small>
                    <strong>
                      {game.homeTeamName}
                      <br />
                      vs {game.awayTeamName}
                    </strong>
                    <span>{game.stadiumName}</span>
                  </div>
                  <strong>
                    {game.homeTeamName} vs {game.awayTeamName}
                  </strong>
                  <span>{formatKstShort(game.startsAt)}</span>
                </Link>
              )
            })}
          </div>
        )}
      </div>
    </section>
  )
}
