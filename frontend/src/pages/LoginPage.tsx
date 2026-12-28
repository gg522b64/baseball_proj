import { useState, type FormEvent } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { ApiError } from '../api/client'
import { useAuth } from '../auth/AuthContext'
import { Banner } from '../components/Feedback'

export function LoginPage() {
  const { login, expiredNotice } = useAuth()
  const navigate = useNavigate()
  const [params] = useSearchParams()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)

  async function onSubmit(event: FormEvent) {
    event.preventDefault()
    setSubmitting(true)
    setError(null)
    try {
      await login(email, password)
      navigate(params.get('next') || '/')
    } catch (err) {
      setError(err instanceof ApiError ? err.message : '로그인하지 못했습니다.')
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <section className="auth-panel panel">
      <p className="eyebrow">계정</p>
      <h1>로그인</h1>
      {expiredNotice ? <Banner tone="warning">로그인이 만료되었습니다. 다시 로그인해 주세요.</Banner> : null}
      {error ? <Banner tone="danger">{error}</Banner> : null}
      <form onSubmit={onSubmit} className="form">
        <label>
          이메일
          <input type="email" value={email} onChange={(e) => setEmail(e.target.value)} required autoComplete="username" />
        </label>
        <label>
          비밀번호
          <input
            type="password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            required
            minLength={8}
            autoComplete="current-password"
          />
        </label>
        <button type="submit" className="btn primary block" disabled={submitting}>
          {submitting ? '로그인 중...' : '로그인'}
        </button>
      </form>
      <p className="muted">
        계정이 없으면 <Link to="/signup">회원가입</Link>을 진행해 주세요.
      </p>
    </section>
  )
}
