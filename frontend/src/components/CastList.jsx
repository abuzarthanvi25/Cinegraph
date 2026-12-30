import { useState } from 'react'
import { Link } from 'react-router-dom'
import { initials, splitRoles } from './format'

const FIRST_ACTORS = 10

function PersonRow({ role, label }) {
  return (
    <Link className="cast-row" to={`/people/${encodeURIComponent(role.personId)}`}>
      <span className="avatar" aria-hidden="true">{initials(role.name)}</span>
      <span>
        <strong>{role.name}</strong>
        <small>{label}</small>
      </span>
    </Link>
  )
}

export default function CastList({ roles }) {
  const [showAll, setShowAll] = useState(false)
  const { directors, actors } = splitRoles(roles)
  const shown = showAll ? actors : actors.slice(0, FIRST_ACTORS)

  return (
    <section className="panel cast-panel">
      <div className="panel-heading">
        <h2>Cast and directors</h2>
        {actors.length > FIRST_ACTORS && (
          <>
            <span className="muted">
              {showAll ? `All ${actors.length} actors` : `First ${FIRST_ACTORS} of ${actors.length} actors`}
            </span>
            <button type="button" className="secondary" onClick={() => setShowAll(value => !value)}>
              {showAll ? 'Show fewer' : `Show all ${actors.length} actors`}
            </button>
          </>
        )}
      </div>

      {roles.length === 0 && <p className="muted">No principal credits in IMDb for this movie.</p>}
      {directors.length > 0 && (
        <div className="cast-directors">
          {directors.map(role => <PersonRow key={role.personId} role={role} label="Director" />)}
        </div>
      )}
      <div className="cast-grid">
        {shown.map(role => <PersonRow key={role.personId} role={role} label="Actor" />)}
      </div>
    </section>
  )
}
