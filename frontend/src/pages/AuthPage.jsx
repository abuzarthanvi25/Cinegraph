import { useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { useAuth } from '../context/AuthContext'

export default function AuthPage({ register = false }) {
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [confirmation, setConfirmation] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const { login } = useAuth()
  const navigate = useNavigate()

  async function submit(event) {
    event.preventDefault()
    if (register && password !== confirmation) {
      setError('Passwords do not match.')
      return
    }
    setBusy(true)
    setError('')
    try {
      const result = await login(register ? 'register' : 'login', { username, password })
      navigate('/account', { replace: true, state: { graphPending: result.graphPending } })
    } catch (failure) {
      setError(failure.message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <section className="panel auth-card">
      <h1>{register ? 'Create account' : 'Welcome back'}</h1>
      <p className="muted">Manage your profile and movie ratings.</p>
      <form onSubmit={submit}>
        <label>Username
          <input autoComplete="username" required value={username}
            minLength={register ? 3 : undefined} maxLength={48}
            onChange={event => setUsername(event.target.value)} />
        </label>
        <label>Password
          <input type="password" autoComplete={register ? 'new-password' : 'current-password'}
            minLength={register ? 8 : undefined} required value={password}
            onChange={event => setPassword(event.target.value)} />
        </label>
        {register && <label>Confirm password
          <input type="password" autoComplete="new-password" required value={confirmation}
            onChange={event => setConfirmation(event.target.value)} />
        </label>}
        {error && <p className="notice error" role="alert">{error}</p>}
        <button disabled={busy}>{busy ? 'Please wait…' : register ? 'Create account' : 'Log in'}</button>
      </form>
      <p>{register ? <Link to="/login">Already have an account? Log in</Link>
        : <Link to="/register">New to CineGraph? Register</Link>}</p>
    </section>
  )
}
