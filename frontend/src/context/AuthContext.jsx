/* eslint-disable react-refresh/only-export-components */
import { createContext, useContext, useEffect, useRef, useState } from 'react'
import { authenticate, me } from '../api/session'
import { SESSION_EXPIRED, TOKEN_KEY } from '../api/client'
import { tokenClaims } from './session'

const AuthContext = createContext(null)

export function AuthProvider({ children }) {
  const [account, updateAccount] = useState(null)
  const [checking, setChecking] = useState(() => Boolean(sessionStorage.getItem(TOKEN_KEY)))
  const [sessionError, setSessionError] = useState('')
  const generation = useRef(0)

  useEffect(() => {
    function expire() {
      generation.current += 1
      sessionStorage.removeItem(TOKEN_KEY)
      updateAccount(null)
      setChecking(false)
    }
    window.addEventListener(SESSION_EXPIRED, expire)
    function checkExpiry() {
      const token = sessionStorage.getItem(TOKEN_KEY)
      if (token && !tokenClaims(token)) expire()
    }
    const timer = window.setInterval(checkExpiry, 1000)
    return () => {
      window.clearInterval(timer)
      window.removeEventListener(SESSION_EXPIRED, expire)
    }
  }, [])

  useEffect(() => {
    const token = sessionStorage.getItem(TOKEN_KEY)
    if (!token) return
    const controller = new AbortController()
    const current = generation.current
    // Restore from the account endpoint, never trust an account stored in browser state.
    Promise.resolve().then(async () => {
      const claims = tokenClaims(token)
      if (!claims) throw new Error('Session expired')
      const user = await me({ token, signal: controller.signal })
      if (controller.signal.aborted || current !== generation.current) return
      if (!user || user.id !== claims.sub) throw new Error('Invalid account response')
      updateAccount({ ...user, role: claims.role })
    }).catch(error => {
      if (controller.signal.aborted || current !== generation.current) return
      sessionStorage.removeItem(TOKEN_KEY)
      updateAccount(null)
      setSessionError(error.message)
    }).finally(() => {
      if (!controller.signal.aborted && current === generation.current) setChecking(false)
    })
    return () => controller.abort()
  }, [])

  async function login(mode, credentials) {
    const current = ++generation.current
    const result = await authenticate(mode, credentials).finally(() => {
      if (current === generation.current) setChecking(false)
    })
    const claims = tokenClaims(result?.token)
    if (!claims || result.account?.id !== claims.sub) throw new Error('Invalid sign-in response')
    if (current !== generation.current) return result
    sessionStorage.setItem(TOKEN_KEY, result.token)
    updateAccount({ ...result.account, role: claims.role })
    setSessionError('')
    setChecking(false)
    return result
  }

  function setAccount(user) {
    const claims = tokenClaims(sessionStorage.getItem(TOKEN_KEY))
    if (claims && user?.id === claims.sub) updateAccount({ ...user, role: claims.role })
  }

  function logout() {
    generation.current += 1
    sessionStorage.removeItem(TOKEN_KEY)
    updateAccount(null)
    setSessionError('')
    setChecking(false)
  }

  return (
    <AuthContext.Provider value={{ account, checking, sessionError, login, logout, setAccount }}>
      {children}
    </AuthContext.Provider>
  )
}

export function useAuth() {
  return useContext(AuthContext)
}
