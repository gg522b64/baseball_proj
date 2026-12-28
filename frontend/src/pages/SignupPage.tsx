import { useState, type FormEvent } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { ApiError } from '../api/client'
import { useAuth } from '../auth/AuthContext'
import { Banner } from '../components/Feedback'

export function SignupPage() {
  const { signup } = useAuth()
  const navigate = useNavigate()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)

  async function onSubmit(event: FormEvent) {
    event.preventDefault()
    setSubmitting(true)
    setError(null)
    try {
      await signup(email, password)
      navigate('/')
    } catch (err) {
      setError(err instanceof ApiError ? err.message : '회원가입하지 못했습니다.')
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <section className="auth-panel panel">
      <p className="eyebrow">계정</p>
      <h1>회원가입</h1>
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
            maxLength={72}
            autoComplete="new-password"
          />
        </label>
        <p className="muted">비밀번호는 8자 이상 72자 이하여야 합니다.</p>
        <button type="submit" className="btn primary block" disabled={submitting}>
          {submitting ? '가입 중...' : '회원가입'}
        </button>
      </form>
      <p className="muted">
        이미 계정이 있으면 <Link to="/login">로그인</Link>해 주세요.
      </p>
    </section>
  )
}
