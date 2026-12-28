import { Navigate, useLocation } from 'react-router-dom'
import { useAuth } from '../context/AuthContext'
import { allowed } from '../context/session'

export default function Guard({ roles, children }) {
  const { account, checking } = useAuth()
  const location = useLocation()
  if (checking) return <p className="notice" role="status">Checking session…</p>
  if (!account) return <Navigate to="/login" state={{ from: location.pathname }} replace />
  if (!allowed(account.role, roles)) {
    return <p className="notice error" role="alert">You do not have permission to access this page.</p>
  }
  return children
}
