import { Link, NavLink, Outlet, useNavigate, useLocation } from 'react-router-dom'
import { useAuth } from '../context/AuthContext'
import { allowed } from '../context/session'
import { ADMIN_ROLES, ANALYST_ROLES } from '../constants'
import { useState } from 'react'

export default function Layout() {
  const { account, checking, logout, sessionError } = useAuth()
  const [title, setTitle] = useState('')
  const navigate = useNavigate()
  const location = useLocation()
  const analyst = allowed(account?.role, ANALYST_ROLES)
  const admin = allowed(account?.role, ADMIN_ROLES)

  function search(event) {
    event.preventDefault()
    navigate(title.trim() ? `/?${new URLSearchParams({ q: title.trim() })}` : '/')
  }

  return (
    <>
      <header className="topbar">
        <Link className="brand" to="/">
          <span className="brand-mark" aria-hidden="true">C</span>CineGraph
        </Link>
        <nav aria-label="Main navigation">
          {account && <NavLink to="/for-you">For you</NavLink>}
          <NavLink to="/" end>Catalogue</NavLink>
          <NavLink to="/people">People</NavLink>
          {analyst && <NavLink to="/insights">Insights</NavLink>}
          {analyst && <NavLink to="/talent">Talent</NavLink>}
          {admin && <NavLink to="/admin">Admin</NavLink>}
        </nav>
        <form className="global-search" onSubmit={search} role="search">
          <input aria-label="Search movies by title" placeholder="Search movies by title"
            value={title} onChange={event => setTitle(event.target.value)} />
          <button type="submit" className="search-button">Search</button>
        </form>
        <div className="session">
          {checking ? <span>Checking session…</span> : account ? (
            <>
              <Link to="/account">{account.username}<small>{account.role}</small></Link>
              <button className="logout" onClick={logout}>Log out</button>
            </>
          ) : (
            <>
              <Link className="login-link" to="/login">Log in</Link>
              <Link className="button" to="/register">Create account</Link>
            </>
          )}
        </div>
      </header>
      <main>
        {sessionError && <p className="notice error" role="alert">{sessionError}. Please sign in again.</p>}
        {location.state?.accountDeleted && <p className="notice" role="status">
          {location.state.graphPending ? "Account deleted. Graph update pending." : "Account deleted."}
        </p>}
        <Outlet />
      </main>
      <footer>CineGraph · MovieLens + IMDb · University of Pisa</footer>
    </>
  )
}
