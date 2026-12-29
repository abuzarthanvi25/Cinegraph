import { useState } from 'react'
import { DataTable, Status, fmt } from './Shared'

const MIN_YEAR = 1800
const MAX_YEAR = 2100

const SORT_OPTIONS = [
  ['ratingsPerTitle', 'Ratings per title'],
  ['ratings', 'Total ratings'],
  ['titles', 'Titles'],
  ['avgRating', 'Weighted avg ★'],
]

function parseWholeNumber(raw) {
  const trimmed = String(raw ?? '').trim()
  if (!/^-?\d+$/.test(trimmed)) return null
  const value = Number.parseInt(trimmed, 10)
  return Number.isSafeInteger(value) ? value : null
}

function sortSupplyRows(rows, sortBy) {
  return [...rows].sort((a, b) => {
    const aVal = a?.[sortBy] == null ? -Infinity : Number(a[sortBy])
    const bVal = b?.[sortBy] == null ? -Infinity : Number(b[sortBy])
    if (bVal !== aVal) return bVal - aVal
    return String(a?.genre ?? '').localeCompare(String(b?.genre ?? ''))
  })
}

// Query B panel: title supply vs. rating activity per genre for a release-year range.
export default function SupplyGapPanel({ applied, defaults, state, onApply }) {
  const [draftFrom, setDraftFrom] = useState(String(applied.yearFrom))
  const [draftTo, setDraftTo] = useState(String(applied.yearTo))
  const [draftMinTitles, setDraftMinTitles] = useState(String(applied.minTitles))
  const [sortBy, setSortBy] = useState('ratingsPerTitle')
  const [validationError, setValidationError] = useState('')

  function handleSubmit(event) {
    event.preventDefault()
    const yearFrom = parseWholeNumber(draftFrom)
    const yearTo = parseWholeNumber(draftTo)
    const minTitles = parseWholeNumber(draftMinTitles)

    if (yearFrom === null || yearTo === null || yearFrom < MIN_YEAR || yearTo > MAX_YEAR) {
      setValidationError(`Enter whole release years between ${MIN_YEAR} and ${MAX_YEAR}.`)
      return
    }
    if (yearFrom > yearTo) {
      setValidationError('Release start year cannot be greater than end year.')
      return
    }
    if (minTitles === null || minTitles < 1) {
      setValidationError('Minimum titles must be a positive whole number.')
      return
    }

    setValidationError('')
    onApply({ yearFrom, yearTo, minTitles })
  }

  function handleReset() {
    setDraftFrom(String(defaults.yearFrom))
    setDraftTo(String(defaults.yearTo))
    setDraftMinTitles(String(defaults.minTitles))
    setSortBy('ratingsPerTitle')
    setValidationError('')
    onApply({ ...defaults })
  }

  return (
    <section className="panel insights-panel" aria-labelledby="supply-gap-heading">
      <div className="section-title">
        <div>
          <h2 id="supply-gap-heading" className="with-subtitle">Supply gap</h2>
          <p className="muted subtitle">
            High ratings per title indicate audience demand outpacing catalogue supply
          </p>
        </div>
        <span className="source">MongoDB · Query B</span>
      </div>

      <form className="filters compact insights-filters" onSubmit={handleSubmit} noValidate>
        <div className="insights-filter-row">
          <label htmlFor="supply-from">
            Released from
            <input
              id="supply-from"
              type="number"
              min={MIN_YEAR}
              max={MAX_YEAR}
              step={1}
              value={draftFrom}
              onChange={event => setDraftFrom(event.target.value)}
            />
          </label>

          <label htmlFor="supply-to">
            Released to
            <input
              id="supply-to"
              type="number"
              min={MIN_YEAR}
              max={MAX_YEAR}
              step={1}
              value={draftTo}
              onChange={event => setDraftTo(event.target.value)}
            />
          </label>

          <label htmlFor="supply-min-titles">
            Min titles
            <input
              id="supply-min-titles"
              type="number"
              min={1}
              step={1}
              value={draftMinTitles}
              onChange={event => setDraftMinTitles(event.target.value)}
            />
          </label>

          <label htmlFor="supply-sort">
            Sort table
            <select
              id="supply-sort"
              value={sortBy}
              onChange={event => setSortBy(event.target.value)}
            >
              {SORT_OPTIONS.map(([value, label]) => (
                <option key={value} value={value}>{label}</option>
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

      <Status state={state} empty="No genres meet the selected release-year and minimum-title thresholds.">
        {rows => {
          if (!rows.length) return null
          const sorted = sortSupplyRows(rows, sortBy)
          const maxPerTitle = Math.max(
            1,
            ...sorted.map(row => (row.ratingsPerTitle == null ? 0 : Number(row.ratingsPerTitle) || 0)),
          )

          const columns = [
            ['genre', 'Genre', value => <strong>{value ?? '—'}</strong>],
            ['titles', 'Titles', value => fmt(value)],
            ['ratings', 'Ratings', value => fmt(value)],
            ['ratingsPerTitle', 'Per title', value => {
              const numeric = value == null ? null : Number(value)
              const width = numeric != null && Number.isFinite(numeric)
                ? Math.min(100, Math.max(0, (numeric / maxPerTitle) * 100))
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
            ['avgRating', 'Avg ★', value => (value == null ? '—' : Number(value).toFixed(2))],
          ]

          return (
            <>
              <DataTable rows={sorted} columns={columns} />
              <p className="muted panel-note">
                Avg ★ is weighted by total ratings; genres with zero ratings display —.
              </p>
            </>
          )
        }}
      </Status>
    </section>
  )
}
