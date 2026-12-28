import { useState, type FormEvent } from 'react'
import { NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom'
import { useAuth } from '../auth/AuthContext'
import { Banner } from './Feedback'

export function Layout() {
  const { user, logout, expiredNotice, clearExpiredNotice } = useAuth()
  const navigate = useNavigate()
  const location = useLocation()
  const [query, setQuery] = useState('')
  const isHome = location.pathname === '/'
  const isWide =
    location.pathname.includes('/seats') || location.pathname.includes('/payment')

  function onSearch(event: FormEvent) {
    event.preventDefault()
    const next = query.trim()
    navigate(next ? `/?q=${encodeURIComponent(next)}` : '/')
  }

  return (
    <div className="app-shell">
      <header className="site-header">
        <div className="header-top">
          <NavLink to="/" className="brand">
            <span className="brand-mark">BB</span>
            <strong>별별 티켓</strong>
          </NavLink>
          <nav className="nav">
            <NavLink to="/" end>
              홈
            </NavLink>
            <NavLink to="/games">경기</NavLink>
            {user ? <NavLink to="/my/reservations">내 예매</NavLink> : null}
            {user ? <NavLink to="/notifications">알림</NavLink> : null}
            {user ? <NavLink to="/cards">테스트 카드</NavLink> : null}
          </nav>
          <form className="header-search" onSubmit={onSearch}>
            <input
              value={query}
              onChange={(event) => setQuery(event.target.value)}
              placeholder="팀명, 구장명을 검색해 주세요."
              aria-label="경기 검색"
            />
            <button type="submit" className="btn ghost">
              검색
            </button>
          </form>
          <div className="header-actions">
            {user ? (
              <>
                <span className="user-chip">
                  {user.email}
                  {user.role === 'ADMIN' ? ' · 관리자' : ''}
                </span>
                <button
                  type="button"
                  className="btn ghost"
                  onClick={() => {
                    logout()
                    navigate('/')
                  }}
                >
                  로그아웃
                </button>
              </>
            ) : (
              <>
                <NavLink to="/login" className="btn ghost">
                  로그인
                </NavLink>
                <NavLink to="/signup" className="btn primary">
                  회원가입
                </NavLink>
              </>
            )}
          </div>
        </div>
      </header>
      <main className={`site-main${isHome ? ' home-main' : ''}${isWide ? ' wide' : ''}`}>
        {expiredNotice ? (
          <Banner tone="warning">
            로그인이 만료되었습니다. 다시 로그인해 주세요.
          </Banner>
        ) : null}
        {expiredNotice ? (
          <button type="button" className="btn secondary notice-action" onClick={clearExpiredNotice}>
            안내 닫기
          </button>
        ) : null}
        <Outlet />
      </main>
      <footer className="site-footer">
        <p>백엔드 포트폴리오 시연용 화면입니다. 실제 결제·발권 서비스가 아닙니다.</p>
      </footer>
    </div>
  )
}
