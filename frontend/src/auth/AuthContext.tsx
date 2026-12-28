import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { fetchMe, login as loginApi, signup as signupApi } from '../api/endpoints'
import { setUnauthorizedHandler } from '../api/client'
import type { MeResponse } from '../types/api'
import { clearAccessToken, readAccessToken, writeAccessToken } from './storage'

interface AuthContextValue {
  user: MeResponse | null
  loading: boolean
  expiredNotice: boolean
  login: (email: string, password: string) => Promise<void>
  signup: (email: string, password: string) => Promise<void>
  logout: () => void
  clearExpiredNotice: () => void
}

const AuthContext = createContext<AuthContextValue | null>(null)

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<MeResponse | null>(null)
  const [loading, setLoading] = useState(true)
  const [expiredNotice, setExpiredNotice] = useState(false)

  const logout = useCallback(() => {
    clearAccessToken()
    setUser(null)
  }, [])

  useEffect(() => {
    setUnauthorizedHandler(() => {
      setUser(null)
      setExpiredNotice(true)
    })
    return () => setUnauthorizedHandler(null)
  }, [])

  useEffect(() => {
    const token = readAccessToken()
    if (!token) {
      setLoading(false)
      return
    }
    fetchMe()
      .then(setUser)
      .catch(() => {
        clearAccessToken()
        setUser(null)
      })
      .finally(() => setLoading(false))
  }, [])

  const login = useCallback(async (email: string, password: string) => {
    const token = await loginApi({ email, password })
    writeAccessToken(token.accessToken)
    const me = await fetchMe()
    setUser(me)
    setExpiredNotice(false)
  }, [])

  const signup = useCallback(async (email: string, password: string) => {
    await signupApi({ email, password })
    await login(email, password)
  }, [login])

  const value = useMemo(
    () => ({
      user,
      loading,
      expiredNotice,
      login,
      signup,
      logout,
      clearExpiredNotice: () => setExpiredNotice(false),
    }),
    [user, loading, expiredNotice, login, signup, logout],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth(): AuthContextValue {
  const context = useContext(AuthContext)
  if (!context) {
    throw new Error('AuthProvider가 필요합니다.')
  }
  return context
}
