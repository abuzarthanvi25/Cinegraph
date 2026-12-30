import { startTransition, useState } from 'react'
import { useLocation, useNavigate } from 'react-router-dom'
import { editAccount, deleteAccount } from '../api/accounts'
import { useAuth } from '../context/AuthContext'
import PageHeader from '../components/PageHeader'
import Modal from '../components/Modal'
import AccountRatings from './AccountRatings'

export default function AccountPage() {
  const { account, setAccount, logout } = useAuth()
  const navigate = useNavigate()
  const location = useLocation()
  const [username, setUsername] = useState(account.username)
  const [currentPassword, setCurrent] = useState('')
  const [password, setPassword] = useState('')
  const [note, setNote] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [confirm, setConfirm] = useState(false)

  async function save(event) {
    event.preventDefault()
    setBusy(true)
    setNote('')
    setError('')
    try {
      const updated = await editAccount({ username, currentPassword, password })
      setAccount(updated)
      setUsername(updated.username)
      setCurrent('')
      setPassword('')
      setNote('Account updated.')
    } catch (failure) {
      setError(failure.message)
    } finally {
      setBusy(false)
    }
  }

  async function remove() {
    setBusy(true)
    setError('')
    try {
      const result = await deleteAccount()
      // Router navigation runs as a transition; logging out in the same transition stops the Guard
      // from redirecting to /login before the catalogue renders.
      startTransition(() => {
        navigate('/', { replace: true, state: { accountDeleted: true, graphPending: result.graphPending } })
        logout()
      })
    } catch (failure) {
      setError(failure.message)
      setConfirm(false)
    } finally {
      setBusy(false)
    }
  }

  return (
    <>
      <PageHeader title="My account" description={account.role + ' · ' + account.username} />
      {location.state?.graphPending && <p className="notice">Account saved. Graph update pending.</p>}
      <div className="account-grid">
        <section className="panel">
          <h2>Profile</h2>
          <form onSubmit={save}>
            <label>Username<input value={username} required minLength={3} maxLength={48}
              autoComplete="username" onChange={event => setUsername(event.target.value)} /></label>
            <label>Current password<input type="password" value={currentPassword}
              autoComplete="current-password" required onChange={event => setCurrent(event.target.value)} /></label>
            <label>New password (optional)<input type="password" value={password}
              autoComplete="new-password" minLength={8} onChange={event => setPassword(event.target.value)} /></label>
            {note && <p className="notice" role="status">{note}</p>}
            {error && <p className="notice error" role="alert">{error}</p>}
            <button disabled={busy}>Save changes</button>
          </form>
          <hr />
          <div className="account-actions">
            <button className="secondary" onClick={() => { logout(); navigate('/') }}>Log out</button>
            {account.role !== 'ADMIN' && <button className="danger" disabled={busy}
              onClick={() => setConfirm(true)}>Delete account</button>}
          </div>
          <Modal open={confirm} title="Delete your account?" onClose={() => !busy && setConfirm(false)}
            actions={<><button className="secondary" disabled={busy} onClick={() => setConfirm(false)}>Cancel</button>
              <button className="danger" disabled={busy} onClick={remove}>Delete account</button></>}>
            <p>This removes your account and ratings. Graph updates may take longer if Neo4j is unavailable.</p>
          </Modal>
        </section>
        <AccountRatings />
      </div>
    </>
  )
}
