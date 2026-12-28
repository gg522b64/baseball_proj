import { Link, useSearchParams } from 'react-router-dom'
import { fetchGames } from '../api/endpoints'
import { EmptyState, ErrorState, LoadingState } from '../components/Feedback'
import { TeamMark } from '../components/TeamMark'
import { useAsync } from '../hooks/useAsync'
import { matchesGameQuery } from '../utils/gameSearch'
import { formatKst, formatKstShort, salePhase, salePhaseLabel } from '../utils/time'

export function GamesPage() {
  const [params] = useSearchParams()
  const query = params.get('q') ?? ''
  const { data, error, loading, reload } = useAsync(() => fetchGames(), [])

  if (loading) {
    return <LoadingState label="경기 목록을 불러오는 중입니다." />
  }
  if (error) {
    return <ErrorState message={error} onRetry={() => reload().catch(() => undefined)} />
  }
  if (!data || data.length === 0) {
    return (
      <EmptyState
        title="등록된 경기가 없습니다"
        description="현재 조회할 수 있는 경기가 없습니다. 데모 데이터가 준비되면 이 목록에 표시됩니다."
      />
    )
  }

  const games = data.filter((game) => matchesGameQuery(game, query))

  return (
    <section>
      <div className="page-head">
        <div>
          <p className="eyebrow">경기 일정</p>
          <h1>예매 가능한 경기</h1>
        </div>
        <p className="muted">판매 여부는 화면 안내용이며, 실제 선점 가능 여부는 서버가 판단합니다.</p>
      </div>
      {games.length === 0 ? (
        <EmptyState title="검색 결과가 없습니다" description="다른 팀명이나 구장명으로 다시 검색해 주세요." />
      ) : (
        <div className="game-grid">
          {games.map((game) => {
            const phase = salePhase(game.salesStartsAt, game.startsAt)
            return (
              <article key={game.id} className="game-card">
                <div className="game-card-top">
                  <span className={`pill ${phase}`}>{salePhaseLabel(phase)}</span>
                  <span className="muted">{formatKstShort(game.startsAt)}</span>
                </div>
                <div className="matchup">
                  <div>
                    <TeamMark name={game.homeTeamName} tone="home" />
                    <strong>{game.homeTeamName}</strong>
                    <small>홈</small>
                  </div>
                  <span className="vs">VS</span>
                  <div>
                    <TeamMark name={game.awayTeamName} tone="away" />
                    <strong>{game.awayTeamName}</strong>
                    <small>원정</small>
                  </div>
                </div>
                <dl className="meta-list">
                  <div>
                    <dt>경기장</dt>
                    <dd>
                      {game.stadiumName} · {game.stadiumCity}
                    </dd>
                  </div>
                  <div>
                    <dt>판매 시작</dt>
                    <dd>{formatKst(game.salesStartsAt)}</dd>
                  </div>
                </dl>
                <Link to={`/games/${game.id}/seats`} className={`btn ${phase === 'onsale' ? 'primary' : 'secondary'} block`}>
                  {phase === 'onsale' ? '좌석 선택' : '좌석 보기'}
                </Link>
              </article>
            )
          })}
        </div>
      )}
    </section>
  )
}
