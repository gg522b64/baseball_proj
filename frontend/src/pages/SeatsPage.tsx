import { useCallback, useEffect, useMemo, useState } from 'react'
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom'
import { ApiError } from '../api/client'
import { fetchGame, fetchSeats, holdSeat } from '../api/endpoints'
import { useAuth } from '../auth/AuthContext'
import { Banner, EmptyState, ErrorState, LoadingState } from '../components/Feedback'
import { StadiumMap } from '../components/StadiumMap'
import type { GameSeat, PublicGame, PublicSectionPrice } from '../types/api'
import { formatWon } from '../utils/format'
import { canSelectSeat, groupSeatsByRow, seatStatusLabel, seatVisual } from '../utils/seat'
import { formatKst, salePhase } from '../utils/time'

export function SeatsPage() {
  const { gameId } = useParams()
  const [params, setParams] = useSearchParams()
  const navigate = useNavigate()
  const { user } = useAuth()
  const id = Number(gameId)
  const sectionParam = params.get('sectionId')
  const sectionId = sectionParam ? Number(sectionParam) : NaN
  const hasSection = Number.isFinite(sectionId)

  const [game, setGame] = useState<PublicGame | null>(null)
  const [seats, setSeats] = useState<GameSeat[]>([])
  const [selectedSection, setSelectedSection] = useState<PublicSectionPrice | null>(null)
  const [selected, setSelected] = useState<GameSeat | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)
  const [holdError, setHoldError] = useState<string | null>(null)
  const [holding, setHolding] = useState(false)
  const [zoom, setZoom] = useState(1)

  const loadGame = useCallback(async () => {
    const gameResult = await fetchGame(id)
    setGame(gameResult)
    return gameResult
  }, [id])

  const loadSeats = useCallback(async () => {
    if (!hasSection) {
      setSeats([])
      return
    }
    const seatResult = await fetchSeats(id, sectionId)
    setSeats(seatResult)
    setSelected((current) => seatResult.find((seat) => seat.seatId === current?.seatId) ?? null)
  }, [hasSection, id, sectionId])

  const load = useCallback(async () => {
    setError(null)
    try {
      const gameResult = await loadGame()
      if (hasSection) {
        const section = gameResult.sectionPrices.find((item) => item.sectionId === sectionId) ?? null
        setSelectedSection(section)
        await loadSeats()
      }
    } catch (err) {
      setError(err instanceof ApiError ? err.message : '좌석 정보를 불러오지 못했습니다.')
    } finally {
      setLoading(false)
    }
  }, [hasSection, loadGame, loadSeats, sectionId])

  useEffect(() => {
    if (!Number.isFinite(id)) {
      setLoading(false)
      setError('올바르지 않은 경기 번호입니다.')
      return
    }
    setLoading(true)
    load()
    if (!hasSection) {
      return
    }
    const timer = window.setInterval(() => {
      loadSeats().catch(() => undefined)
    }, 8000)
    return () => window.clearInterval(timer)
  }, [hasSection, id, load, loadSeats])

  const rows = useMemo(() => groupSeatsByRow(seats), [seats])
  const section = game?.sectionPrices.find((item) => item.sectionId === sectionId) ?? selectedSection
  const phase = game ? salePhase(game.salesStartsAt, game.startsAt) : 'closed'

  function openSection(next: PublicSectionPrice) {
    setSelectedSection(next)
    setSelected(null)
    setParams({ sectionId: String(next.sectionId) })
  }

  function backToMap() {
    setSelected(null)
    setHoldError(null)
    setParams({})
  }

  async function onHold() {
    if (!selected) {
      return
    }
    if (!user) {
      navigate(`/login?next=${encodeURIComponent(`/games/${id}/seats?sectionId=${sectionId}`)}`)
      return
    }
    setHolding(true)
    setHoldError(null)
    try {
      const held = await holdSeat(id, selected.seatId)
      navigate(`/reservations/${held.reservationId}/payment`)
    } catch (err) {
      if (err instanceof ApiError) {
        setHoldError(err.message)
        if (err.code === 'SEAT_NOT_AVAILABLE' || err.status === 409) {
          await loadSeats()
          setSelected(null)
        }
      } else {
        setHoldError('선점 요청을 보내지 못했습니다.')
      }
    } finally {
      setHolding(false)
    }
  }

  if (loading) {
    return <LoadingState label="좌석 정보를 불러오는 중입니다." />
  }
  if (error) {
    return <ErrorState message={error} onRetry={() => load()} />
  }
  if (!game) {
    return <ErrorState message="경기를 찾을 수 없습니다." />
  }
  if (hasSection && !section) {
    return (
      <ErrorState
        message="선택한 구역을 찾을 수 없습니다. 배치도에서 다시 골라 주세요."
        onRetry={() => backToMap()}
      />
    )
  }

  return (
    <section className="booking-shell">
      <div className="booking-top">
        <div>
          <p className="eyebrow">좌석 선택</p>
          <h1>
            {game.homeTeamName} vs {game.awayTeamName}
          </h1>
          <p className="muted">
            {game.stadiumName} · {formatKst(game.startsAt)}
          </p>
        </div>
        <Link to="/games" className="btn ghost">
          경기 목록
        </Link>
      </div>

      {phase !== 'onsale' ? (
        <Banner tone="warning">화면상 판매 중이 아닙니다. 선점 가능 여부는 서버 응답으로 최종 확인합니다.</Banner>
      ) : null}
      {holdError ? <Banner tone="danger">{holdError}</Banner> : null}

      <div className="booking-layout">
        <div className="booking-stage">
          {!hasSection ? (
            <>
              <p className="muted">배치도에서 구역을 클릭하면 해당 구역 좌석을 선택할 수 있습니다.</p>
              <StadiumMap
                sections={game.sectionPrices}
                selectedCode={selectedSection?.sectionCode}
                onSelect={openSection}
              />
            </>
          ) : (
            <>
              <div className="legend" aria-label="좌석 상태 범례">
                <span className="legend-item available">선택 가능</span>
                <span className="legend-item held">선점 중</span>
                <span className="legend-item sold">판매 완료</span>
                <span className="legend-item unsold">판매 대상 아님</span>
                <span className="legend-item unavailable">예매 불가</span>
              </div>
              <div className="zoom-controls">
                <button type="button" className="btn secondary" onClick={() => setZoom((value) => Math.max(0.7, value - 0.1))}>
                  -
                </button>
                <button type="button" className="btn secondary" onClick={() => setZoom((value) => Math.min(1.4, value + 0.1))}>
                  +
                </button>
                <button type="button" className="btn secondary" onClick={() => loadSeats().catch(() => undefined)}>
                  좌석 새로고침
                </button>
              </div>
              {seats.length === 0 ? (
                <EmptyState title="표시할 좌석이 없습니다" description="이 구역에서 조회된 좌석이 없습니다." />
              ) : (
                <div className="seat-board">
                  <p className="seat-board-caption">
                    {section?.sectionCode} 구역 · 행과 번호로 배치한 가상 좌석입니다.
                  </p>
                  <div className="seat-scale" style={{ transform: `scale(${zoom})` }}>
                    {rows.map((row) => (
                      <div key={row.rowLabel} className="seat-row">
                        <span className="row-label">{row.rowLabel}</span>
                        <div className="seat-row-grid">
                          {row.seats.map((seat) => {
                            const visual = seatVisual(seat)
                            const selectable = canSelectSeat(seat)
                            const isSelected = selected?.seatId === seat.seatId
                            return (
                              <button
                                key={seat.seatId}
                                type="button"
                                className={`seat ${visual}${isSelected ? ' selected' : ''}`}
                                disabled={!selectable}
                                aria-pressed={isSelected}
                                aria-label={`${seat.rowLabel}열 ${seat.seatNumber}번, ${seatStatusLabel(seat)}`}
                                onClick={() => setSelected(seat)}
                              >
                                {seat.seatNumber}
                              </button>
                            )
                          })}
                        </div>
                      </div>
                    ))}
                  </div>
                </div>
              )}
            </>
          )}
        </div>

        <aside className="booking-side">
          {!hasSection ? (
            <>
              <h2>구역 선택</h2>
              <p className="muted">왼쪽 배치도에서 판매 구역을 클릭해 주세요. 클릭하면 해당 구역 좌석 선택으로 이동합니다.</p>
            </>
          ) : (
            <>
              <h2>선택한 좌석</h2>
              <ol className="booking-steps">
                <li>구역 배치도에서 구역 선택</li>
                <li className="active">해당 구역 좌석 선택</li>
                <li>결제</li>
              </ol>
              {selected ? (
                <div className="side-seat">
                  <strong>
                    {selected.sectionCode} {selected.rowLabel}열 {selected.seatNumber}번
                  </strong>
                  <span>{formatWon(selected.price)}</span>
                  <small className="muted">{seatStatusLabel(selected)}</small>
                </div>
              ) : (
                <p className="muted">선택 가능한 좌석 1개를 골라 주세요.</p>
              )}
              <button type="button" className="btn primary block" disabled={!selected || holding} onClick={onHold}>
                {holding ? '선점 중...' : user ? '예매하기' : '로그인 후 선점하기'}
              </button>
              <button type="button" className="btn secondary block" onClick={backToMap}>
                배치도로 돌아가기
              </button>
            </>
          )}
        </aside>
      </div>
    </section>
  )
}
