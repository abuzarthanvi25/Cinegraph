import { Link, NavLink, useLocation } from 'react-router-dom'

// Shared shell for all /admin/** pages: left admin navigation, breadcrumbs, and page header.
export default function AdminLayout({ title, subtitle, crumbs, action, children }) {
  const location = useLocation()
  const moviesActive = location.pathname === '/admin' || location.pathname.startsWith('/admin/movies')
  const trail = crumbs ?? [
    { label: 'Admin', to: '/admin' },
    { label: title },
  ]

  return (
    <div className="admin-shell">
      <aside className="admin-sidebar" aria-label="Admin console navigation">
        <p className="admin-sidebar-label">Admin console</p>
        <nav className="admin-nav">
          <NavLink
            to="/admin"
            end
            className={() => (moviesActive ? 'admin-nav-link active' : 'admin-nav-link')}
          >
            <strong>Movies</strong>
            <span>Create, edit, delete</span>
          </NavLink>
          <NavLink
            to="/admin/operations"
            className={({ isActive }) => (isActive ? 'admin-nav-link active' : 'admin-nav-link')}
          >
            <strong>Operations</strong>
            <span>Health, people, roles, data</span>
          </NavLink>
        </nav>
        <p className="admin-sidebar-note">
          Every change is written to MongoDB first, then mirrored to the graph.
        </p>
      </aside>

      <section className="admin-main">
        <nav className="admin-breadcrumbs" aria-label="Breadcrumb">
          {trail.map((crumb, index) => {
            const isLast = index === trail.length - 1
            return (
              <span key={`${crumb.label}-${index}`} className="admin-crumb">
                {index > 0 && <span className="admin-crumb-sep" aria-hidden="true">›</span>}
                {crumb.to && !isLast ? (
                  <Link to={crumb.to}>{crumb.label}</Link>
                ) : (
                  <span aria-current={isLast ? 'page' : undefined}>{crumb.label}</span>
                )}
              </span>
            )
          })}
        </nav>

        <div className="page-head admin-page-head">
          <div>
            <h1>{title}</h1>
            {subtitle && <p>{subtitle}</p>}
          </div>
          {action}
        </div>

        {children}
      </section>
    </div>
  )
}
