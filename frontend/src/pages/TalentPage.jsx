import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { getTalent } from '../api/insights'
import { GENRES } from '../constants'
import { DataTable, PageHeader, Status, fmt, useLoad } from '../components/Shared'
import { initials } from '../components/format'

const MIN_YEAR = 1800
const MAX_YEAR = 2100

const ROLE_OPTIONS = [
  ['ACTOR', 'Actors'],
  ['DIRECTOR', 'Directors'],
]

const LIMIT_OPTIONS = [5, 10, 20, 50, 100]

const DEFAULT_TALENT_FILTERS = {
  role: 'ACTOR',
  genre: '',
  yearFrom: 2000,
  minFilms: 3,
  limit: 20,
}

function parseWholeNumber(raw) {
  const trimmed = String(raw ?? '').trim()
  if (!/^-?\d+$/.test(trimmed)) return null
  const value = Number.parseInt(trimmed, 10)
  return Number.isSafeInteger(value) ? value : null
}

// Analyst Talent page: Query D performance ranking (MongoDB) alongside an honest Step 5a
// placeholder for Casting suggestions (Neo4j Query G3).
export default function TalentPage() {
  const [applied, setApplied] = useState(DEFAULT_TALENT_FILTERS)
  const [draftRole, setDraftRole] = useState(DEFAULT_TALENT_FILTERS.role)
  const [draftGenre, setDraftGenre] = useState(DEFAULT_TALENT_FILTERS.genre)
  const [draftYearFrom, setDraftYearFrom] = useState(String(DEFAULT_TALENT_FILTERS.yearFrom))
  const [draftMinFilms, setDraftMinFilms] = useState(String(DEFAULT_TALENT_FILTERS.minFilms))
  const [draftLimit, setDraftLimit] = useState(String(DEFAULT_TALENT_FILTERS.limit))
  const [validationError, setValidationError] = useState('')

  // AbortController cancels any superseded in-flight Query D request on filter change or unmount.
  const controllerRef = useRef(null)

  useEffect(() => () => {
    controllerRef.current?.abort()
  }, [])

  const talentState = useLoad(
    () => {
      controllerRef.current?.abort()
      const controller = new AbortController()
      controllerRef.current = controller
      return getTalent(
        {
          role: applied.role,
          genre: applied.genre || undefined,
          yearFrom: applied.yearFrom,
          minFilms: applied.minFilms,
          limit: applied.limit,
        },
        { signal: controller.signal },
      )
    },
    [applied.role, applied.genre, applied.yearFrom, applied.minFilms, applied.limit],
  )

  function handleSubmit(event) {
    event.preventDefault()
    const yearFrom = parseWholeNumber(draftYearFrom)
    const minFilms = parseWholeNumber(draftMinFilms)
    const limit = parseWholeNumber(draftLimit)

    if (draftRole !== 'ACTOR' && draftRole !== 'DIRECTOR') {
      setValidationError('Select either Actors or Directors.')
      return
    }
    if (yearFrom === null || yearFrom < MIN_YEAR || yearFrom > MAX_YEAR) {
      setValidationError(`Enter a whole release year between ${MIN_YEAR} and ${MAX_YEAR}.`)
      return
    }
    if (minFilms === null || minFilms < 1) {
      setValidationError('Minimum films must be a positive whole number.')
      return
    }
    if (limit === null || limit < 1 || limit > 100) {
      setValidationError('Result limit must be between 1 and 100.')
      return
    }

    setValidationError('')
    setApplied({
      role: draftRole,
      genre: draftGenre.trim(),
      yearFrom,
      minFilms,
      limit,
    })
  }

  function handleReset() {
    setDraftRole(DEFAULT_TALENT_FILTERS.role)
    setDraftGenre(DEFAULT_TALENT_FILTERS.genre)
    setDraftYearFrom(String(DEFAULT_TALENT_FILTERS.yearFrom))
    setDraftMinFilms(String(DEFAULT_TALENT_FILTERS.minFilms))
    setDraftLimit(String(DEFAULT_TALENT_FILTERS.limit))
    setValidationError('')
    setApplied({ ...DEFAULT_TALENT_FILTERS })
  }

  const roleHeading = applied.role === 'DIRECTOR' ? 'Director' : 'Actor'
  const rolePlural = applied.role === 'DIRECTOR' ? 'directors' : 'actors'
  const emptyMessage = applied.genre
    ? `No ${rolePlural} match ${applied.genre} since ${applied.yearFrom} with at least ${applied.minFilms} films.`
    : `No ${rolePlural} match releases since ${applied.yearFrom} with at least ${applied.minFilms} films.`

  return (
    <div className="talent-page">
      <PageHeader
        title="Talent"
        description="Who draws audiences across credited films, and where casting recommendations will appear."
        action={<span className="source">MongoDB analytics · Query D</span>}
      />

      <div className="talent-layout">
        <section className="panel insights-panel" aria-labelledby="talent-performance-heading">
          <div className="section-title">
            <div>
              <h2 id="talent-performance-heading" className="with-subtitle">Talent performance</h2>
              <p className="muted subtitle">
                Actors or directors whose movies draw the most ratings and the highest weighted scores
              </p>
            </div>
            <span className="source">MongoDB · Query D</span>
          </div>

          <form className="filters compact insights-filters" onSubmit={handleSubmit} noValidate>
            <div className="insights-filter-row">
              <div className="role-switch" role="group" aria-label="Credit role">
                {ROLE_OPTIONS.map(([value, label]) => (
                  <button
                    key={value}
                    type="button"
                    aria-pressed={draftRole === value}
                    className={draftRole === value ? 'selected' : ''}
                    onClick={() => setDraftRole(value)}
                  >
                    {label}
                  </button>
                ))}
              </div>

              <label htmlFor="talent-genre">
                Genre
                <select
                  id="talent-genre"
                  value={draftGenre}
                  onChange={event => setDraftGenre(event.target.value)}
                >
                  <option value="">All genres</option>
                  {GENRES.map(genre => (
                    <option key={genre} value={genre}>{genre}</option>
                  ))}
                </select>
              </label>

              <label htmlFor="talent-year-from">
                Released from
                <input
                  id="talent-year-from"
                  type="number"
                  min={MIN_YEAR}
                  max={MAX_YEAR}
                  step={1}
                  value={draftYearFrom}
                  onChange={event => setDraftYearFrom(event.target.value)}
                />
              </label>

              <label htmlFor="talent-min-films">
                Min films
                <input
                  id="talent-min-films"
                  type="number"
                  min={1}
                  step={1}
                  value={draftMinFilms}
                  onChange={event => setDraftMinFilms(event.target.value)}
                />
              </label>

              <label htmlFor="talent-limit">
                Show
                <select
                  id="talent-limit"
                  value={draftLimit}
                  onChange={event => setDraftLimit(event.target.value)}
                >
                  {LIMIT_OPTIONS.map(option => (
                    <option key={option} value={String(option)}>Top {option}</option>
                  ))}
                </select>
              </label>

              <div className="insights-filter-actions">
                <button type="submit">Apply</button>
                <button type="button" className="quiet" onClick={handleReset}>Reset</button>
              </div>
            </div>

            {validationError && (
              <p className="notice error" role="alert">{validationError}</p>
            )}
          </form>

          <Status state={talentState} empty={emptyMessage}>
            {rows => {
              if (!Array.isArray(rows) || !rows.length) return null
              const ranked = rows.map((row, index) => ({ ...row, rank: index + 1 }))
              const maxRatings = Math.max(
                1,
                ...ranked.map(row => (row.ratings == null ? 0 : Number(row.ratings) || 0)),
              )

              const columns = [
                ['rank', '#', value => <span className="rank-badge">{value}</span>],
                ['name', roleHeading, (value, row) => {
                  const displayName = value ?? '—'
                  return (
                    <div className="talent-person-cell">
                      <span className="avatar talent-avatar" aria-hidden="true">
                        {initials(displayName)}
                      </span>
                      {row.id ? (
                        <Link to={`/people/${encodeURIComponent(row.id)}`}>
                          <strong>{displayName}</strong>
                        </Link>
                      ) : (
                        <strong>{displayName}</strong>
                      )}
                    </div>
                  )
                }],
                ['films', 'Films', value => fmt(value)],
                ['ratings', 'Ratings drawn', value => {
                  const numeric = value == null ? null : Number(value)
                  const width = numeric != null && Number.isFinite(numeric)
                    ? Math.min(100, Math.max(0, (numeric / maxRatings) * 100))
                    : 0
                  return (
                    <div className="metric-bar-cell">
                      <div className="track metric-bar" aria-hidden="true">
                        <div className="metric-bar-fill gold" style={{ width: `${width}%` }} />
                      </div>
                      <strong>{fmt(value)}</strong>
                    </div>
                  )
                }],
                ['avgRating', 'Weighted avg', value => {
                  if (value == null || !Number.isFinite(Number(value))) {
                    return <span className="muted">—</span>
                  }
                  const formatted = Number(value).toFixed(2)
                  return (
                    <span className="rating-score" aria-label={`${formatted} out of 5 stars`}>
                      <span aria-hidden="true">★ </span>
                      <strong>{formatted}</strong>
                    </span>
                  )
                }],
              ]

              return (
                <>
                  <DataTable rows={ranked} columns={columns} />
                  <p className="muted panel-note">
                    Weighted average = total rating points ÷ total ratings, so heavily rated films
                    count more. Credited talent with zero ratings display —.
                  </p>
                </>
              )
            }}
          </Status>
        </section>

        <aside className="panel casting-placeholder" aria-labelledby="casting-suggestions-heading">
          <div className="section-title">
            <div>
              <h2 id="casting-suggestions-heading" className="with-subtitle">Casting suggestions</h2>
              <p className="muted subtitle">
                Living actors close to a director&apos;s regular cast who have not worked with them
              </p>
            </div>
            <span className="source">Neo4j · Step 5a</span>
          </div>

          <div className="notice" role="status">
            <strong>Unavailable until Step 5a:</strong> Casting suggestions rely on the Neo4j graph
            endpoint (<code>Query G3</code>), which has not been migrated yet. No graph request is
            sent and no placeholder recommendations are fabricated.
          </div>

          <div className="casting-explainer">
            <small className="eyebrow">How suggestions will be found (Query G3)</small>
            <div className="path-flow" aria-label="Planned Neo4j casting traversal path">
              <span>Director</span>
              <i aria-hidden="true">directed →</i>
              <span>Director&apos;s films</span>
              <i aria-hidden="true">← acted in</i>
              <span>Regular cast (2+ films)</span>
              <i aria-hidden="true">acted in →</i>
              <span>Other films</span>
              <i aria-hidden="true">← acted in</i>
              <span>Living actor (not yet cast)</span>
            </div>
          </div>
        </aside>
      </div>
    </div>
  )
}
