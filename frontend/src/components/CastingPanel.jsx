import { useState } from 'react'
import { Link } from 'react-router-dom'
import { getPeople } from '../api/catalogue'
import { getCasting } from '../api/insights'
import { initials, lifespan } from './format'
import SearchInput from './SearchInput'
import Status from './Status'
import { useLoad } from './useLoad'

const LIMIT = 10

// useLoad keeps the previous result (null here) for one render after the search changes, hence `rows ?? []`.

function DirectorSearch({ onPick }) {
  const [draft, setDraft] = useState('')
  const [q, setQ] = useState('')
  const found = useLoad(() => (q ? getPeople({ q, size: 6 }) : Promise.resolve(null)), [q])

  return (
    <>
      <form className="director-search" onSubmit={event => { event.preventDefault(); setQ(draft.trim()) }}>
        <SearchInput value={draft} onChange={setDraft} onClear={() => { setDraft(''); setQ('') }}
          label="Search a director" placeholder="Search a director by name" />
        <button type="submit">Search</button>
      </form>
      {q && (
        <Status state={found} empty="No people match that name.">
          {rows => (
            <ul className="director-results">
              {(rows ?? []).map(person => (
                <li key={person.id}>
                  <button type="button" className="secondary" onClick={() => onPick(person)}>
                    {person.name}
                    <small>{[lifespan(person), person.id].filter(Boolean).join(' · ')}</small>
                  </button>
                </li>
              ))}
            </ul>
          )}
        </Status>
      )}
    </>
  )
}

// Graph query 3, read from Neo4j.
export default function CastingPanel() {
  const [director, setDirector] = useState(null)
  const [minShared, setMinShared] = useState(2)
  const suggestions = useLoad(
    () => (director ? getCasting(director.id, { minShared, limit: LIMIT }) : Promise.resolve(null)),
    [director?.id, minShared],
  )
  const top = suggestions.data?.[0]?.sharedCollaborators || 1

  return (
    <aside className="panel casting-panel" aria-labelledby="casting-suggestions-heading">
      <div className="section-title">
        <div>
          <h2 id="casting-suggestions-heading" className="with-subtitle">Casting suggestions</h2>
          <p className="muted subtitle">
            Living actors close to a director&apos;s regular cast who have not worked with them
          </p>
        </div>
        <span className="source">Neo4j · Graph query 3</span>
      </div>

      <small className="field-label">Director</small>
      {director ? (
        <div className="director-chip">
          <span className="avatar" aria-hidden="true">{initials(director.name)}</span>
          <strong>{director.name}</strong>
          <span className="muted">{director.id}</span>
          <button type="button" className="quiet" onClick={() => setDirector(null)}
            aria-label="Choose another director">✕</button>
        </div>
      ) : <DirectorSearch onPick={setDirector} />}

      <div className="stepper-row">
        <span>Minimum shared co-stars</span>
        <div className="stepper">
          <button type="button" className="secondary" disabled={minShared <= 1}
            onClick={() => setMinShared(value => value - 1)} aria-label="Fewer shared co-stars">−</button>
          <output aria-live="polite">{minShared}</output>
          <button type="button" className="secondary"
            onClick={() => setMinShared(value => value + 1)} aria-label="More shared co-stars">+</button>
        </div>
      </div>

      {director && (
        <Status state={suggestions}
          empty="No suggestions. Try fewer shared co-stars; directors whose actors rarely repeat have no regular cast.">
          {rows => (
            <ol className="casting-list">
              {(rows ?? []).map((person, index) => (
                <li key={person.id}>
                  <span className="rank">{index + 1}</span>
                  <span className="avatar" aria-hidden="true">{initials(person.name)}</span>
                  <Link to={`/people/${encodeURIComponent(person.id)}`}>{person.name}</Link>
                  <span className="casting-bar">
                    <span style={{ width: `${(person.sharedCollaborators / top) * 100}%` }} />
                  </span>
                  <small>{person.sharedCollaborators} shared co-stars</small>
                </li>
              ))}
            </ol>
          )}
        </Status>
      )}

      <div className="casting-explainer">
        <small className="eyebrow">How suggestions are found</small>
        <div className="path-flow" aria-label="Neo4j casting traversal path">
          <span>Director{director && <small>{director.name}</small>}</span>
          <i aria-hidden="true">directed →</i>
          <span>Film<small>their films</small></span>
          <i aria-hidden="true">← acted in</i>
          <span>Regular cast<small>in 2+ of their films</small></span>
          <i aria-hidden="true">acted in →</i>
          <span>Film<small>their other films</small></span>
          <i aria-hidden="true">← acted in</i>
          <span>Suggestion<small>not yet cast</small></span>
        </div>
      </div>
    </aside>
  )
}
