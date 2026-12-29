import { useState } from 'react'
import { GENRES } from '../constants'
import { DataTable, Status, fmt } from './Shared'
import { formatLift } from './analyticsHelpers'

const LIMIT_OPTIONS = [5, 10, 20, 50, 100]

function parseWholeNumber(raw) {
  const trimmed = String(raw ?? '').trim()
  if (!/^-?\d+$/.test(trimmed)) return null
  const value = Number.parseInt(trimmed, 10)
  return Number.isSafeInteger(value) ? value : null
}

// Query C panel: titles rated well above their weighted genre average with low IMDb vote counts.
export default function UnderDiscoveredPanel({ applied, defaults, state, onApply }) {
  const [draftGenre, setDraftGenre] = useState(applied.genre)
  const [draftMinRatings, setDraftMinRatings] = useState(String(applied.minRatings))
  const [draftMaxVotes, setDraftMaxVotes] = useState(String(applied.maxVotes))
  const [draftLimit, setDraftLimit] = useState(String(applied.limit))
  const [validationError, setValidationError] = useState('')

  function handleSubmit(event) {
    event.preventDefault()
    const genre = draftGenre.trim()
    const minRatings = parseWholeNumber(draftMinRatings)
    const maxVotes = parseWholeNumber(draftMaxVotes)
    const limit = parseWholeNumber(draftLimit)

    if (!genre) {
      setValidationError('Select a genre.')
      return
    }
    if (minRatings === null || minRatings < 1) {
      setValidationError('Minimum ratings must be a positive whole number.')
      return
    }
    if (maxVotes === null || maxVotes < 0) {
      setValidationError('Max IMDb votes must be zero or a positive whole number.')
      return
    }
    if (limit === null || limit < 1 || limit > 100) {
      setValidationError('Result limit must be between 1 and 100.')
      return
    }

    setValidationError('')
    onApply({ genre, minRatings, maxVotes, limit })
  }

  function handleReset() {
    setDraftGenre(defaults.genre)
    setDraftMinRatings(String(defaults.minRatings))
    setDraftMaxVotes(String(defaults.maxVotes))
    setDraftLimit(String(defaults.limit))
    setValidationError('')
    onApply({ ...defaults })
  }

  return (
    <section className="panel insights-panel" aria-labelledby="under-discovered-heading">
      <div className="section-title">
        <div>
          <h2 id="under-discovered-heading" className="with-subtitle">Under-discovered titles</h2>
          <p className="muted subtitle">
            Rated above their weighted genre average by our viewers, with low IMDb vote counts:
            candidates to promote or acquire
          </p>
        </div>
        <span className="source">MongoDB · Query C</span>
      </div>

      <form className="filters compact insights-filters" onSubmit={handleSubmit} noValidate>
        <div className="insights-filter-row">
          <label htmlFor="discovery-genre">
            Genre
            <select
              id="discovery-genre"
              value={draftGenre}
              onChange={event => setDraftGenre(event.target.value)}
            >
              {GENRES.map(genre => (
                <option key={genre} value={genre}>{genre}</option>
              ))}
            </select>
          </label>

          <label htmlFor="discovery-min-ratings">
            Min ratings
            <input
              id="discovery-min-ratings"
              type="number"
              min={1}
              step={1}
              value={draftMinRatings}
              onChange={event => setDraftMinRatings(event.target.value)}
            />
          </label>

          <label htmlFor="discovery-max-votes">
            Max IMDb votes
            <input
              id="discovery-max-votes"
              type="number"
              min={0}
              step={100}
              value={draftMaxVotes}
              onChange={event => setDraftMaxVotes(event.target.value)}
            />
          </label>

          <label htmlFor="discovery-limit">
            Show
            <select
              id="discovery-limit"
              value={draftLimit}
              onChange={event => setDraftLimit(event.target.value)}
            >
              {LIMIT_OPTIONS.map(option => (
                <option key={option} value={String(option)}>{option}</option>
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

      <Status state={state} empty="No under-discovered titles match the selected genre and thresholds.">
        {rows => {
          if (!rows.length) return null
          const ranked = rows.map((row, index) => ({ ...row, rank: index + 1 }))
          const maxLift = Math.max(
            0.01,
            ...ranked.map(row => Math.max(0, Number(row.lift) || 0)),
          )

          const columns = [
            ['rank', '#', value => <span className="rank-badge">{value}</span>],
            ['title', 'Title', value => <strong>{value ?? '—'}</strong>],
            ['ratings', 'Ratings', value => fmt(value)],
            ['avgRating', 'Avg ★', value => (value == null ? '—' : Number(value).toFixed(2))],
            ['genreAverage', 'Genre avg', value => (value == null ? '—' : Number(value).toFixed(2))],
            ['lift', 'Lift over genre', value => {
              const numeric = value == null ? null : Number(value)
              const width = numeric != null && Number.isFinite(numeric) && numeric > 0
                ? Math.min(100, (numeric / maxLift) * 100)
                : 0
              const liftClass = numeric != null && numeric > 0 ? 'good' : 'muted'
              return (
                <div className="metric-bar-cell">
                  <div className="track metric-bar" aria-hidden="true">
                    <div className="metric-bar-fill teal" style={{ width: `${width}%` }} />
                  </div>
                  <strong className={liftClass}>{formatLift(value)}</strong>
                </div>
              )
            }],
            ['imdbVotes', 'IMDb votes', value => fmt(value)],
            ['id', 'Movie details', (_value, row) => (
              <button
                type="button"
                className="secondary pending-action"
                disabled
                title="Movie details pages are scheduled for Step 5a"
                aria-label={`Movie details for ${row.title ?? 'this title'} are not yet available (planned for Step 5a)`}
              >
                Pending (Step 5a)
              </button>
            )],
          ]

          return (
            <>
              <DataTable rows={ranked} columns={columns} />
              <p className="muted panel-note">
                Genre baseline is computed across all rated titles in {applied.genre} before applying
                the IMDb vote ceiling. Movie details pages are not yet implemented (planned for Step 5a).
              </p>
            </>
          )
        }}
      </Status>
    </section>
  )
}
