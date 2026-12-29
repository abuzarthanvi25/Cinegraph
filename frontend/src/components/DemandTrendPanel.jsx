import { useState } from 'react'
import { GENRES } from '../constants'
import { Chip, DataTable, Status, fmt } from './Shared'
import TrendChart from './TrendChart'
import { DEFAULT_TREND_GENRES, formatGrowth, pivotTrendRows } from './analyticsHelpers'

const MIN_YEAR = 1800
const MAX_YEAR = 2100

function parseWholeNumber(raw) {
  const trimmed = String(raw ?? '').trim()
  if (!/^-?\d+$/.test(trimmed)) return null
  const value = Number.parseInt(trimmed, 10)
  return Number.isSafeInteger(value) ? value : null
}

function growthClass(value) {
  if (value === null || value === undefined) return 'muted'
  const number = Number(value)
  if (!Number.isFinite(number) || Math.abs(number) < 0.05) return 'muted'
  return number > 0 ? 'good' : 'danger-text'
}

const TABLE_COLUMNS = [
  ['genre', 'Genre'],
  ['year', 'Year', value => (value == null ? '—' : String(value))],
  ['ratings', 'Ratings', value => fmt(value)],
  ['avgRating', 'Avg ★', value => (value == null ? '—' : Number(value).toFixed(2))],
  ['growthPct', 'YoY growth', value => <span className={growthClass(value)}>{formatGrowth(value)}</span>],
]

// Query A panel: genre demand trend over calendar years with optional multi-genre comparison.
export default function DemandTrendPanel({ applied, defaults, state, onApply }) {
  const [draftGenres, setDraftGenres] = useState(applied.genres)
  const [draftFrom, setDraftFrom] = useState(String(applied.from))
  const [draftTo, setDraftTo] = useState(String(applied.to))
  const [validationError, setValidationError] = useState('')
  const [pickerOpen, setPickerOpen] = useState(false)

  function toggleGenre(genre) {
    setDraftGenres(current =>
      current.includes(genre) ? current.filter(item => item !== genre) : [...current, genre],
    )
  }

  function handleSubmit(event) {
    event.preventDefault()
    const from = parseWholeNumber(draftFrom)
    const to = parseWholeNumber(draftTo)

    if (from === null || to === null || from < MIN_YEAR || to > MAX_YEAR) {
      setValidationError(`Enter whole calendar years between ${MIN_YEAR} and ${MAX_YEAR}.`)
      return
    }
    if (from > to) {
      setValidationError('Start year cannot be greater than end year.')
      return
    }

    setValidationError('')
    onApply({ genres: [...draftGenres], from, to })
  }

  function handleReset() {
    setDraftGenres(defaults.genres)
    setDraftFrom(String(defaults.from))
    setDraftTo(String(defaults.to))
    setValidationError('')
    onApply({ genres: [...defaults.genres], from: defaults.from, to: defaults.to })
  }

  const selectedSummary = draftGenres.length === 0
    ? 'All genres'
    : draftGenres.length <= 4
      ? draftGenres.join(', ')
      : `${draftGenres.slice(0, 3).join(', ')} +${draftGenres.length - 3}`

  return (
    <section className="panel insights-panel" aria-labelledby="demand-trend-heading">
      <div className="section-title">
        <div>
          <h2 id="demand-trend-heading" className="with-subtitle">Genre demand trend</h2>
          <p className="muted subtitle">
            Ratings per calendar year by genre, and growth vs the immediately preceding calendar year
          </p>
        </div>
        <span className="source">MongoDB · Query A</span>
      </div>

      <form className="filters compact insights-filters" onSubmit={handleSubmit} noValidate>
        <div className="insights-filter-row">
          <label htmlFor="trend-from">
            From year
            <input
              id="trend-from"
              type="number"
              min={MIN_YEAR}
              max={MAX_YEAR}
              step={1}
              value={draftFrom}
              onChange={event => setDraftFrom(event.target.value)}
            />
          </label>

          <label htmlFor="trend-to">
            To year
            <input
              id="trend-to"
              type="number"
              min={MIN_YEAR}
              max={MAX_YEAR}
              step={1}
              value={draftTo}
              onChange={event => setDraftTo(event.target.value)}
            />
          </label>

          <div className="insights-filter-actions">
            <button
              type="button"
              className="secondary"
              aria-expanded={pickerOpen}
              aria-controls="trend-genre-picker"
              onClick={() => setPickerOpen(open => !open)}
            >
              Genres: {selectedSummary}
            </button>
            <button type="submit">Apply</button>
            <button type="button" className="quiet" onClick={handleReset}>Reset</button>
          </div>
        </div>

        {pickerOpen && (
          <fieldset id="trend-genre-picker" className="genre-picker">
            <legend>Compare genres (leave empty to query all genres)</legend>
            <div className="genre-picker-actions">
              <button
                type="button"
                className="quiet"
                onClick={() => setDraftGenres([...DEFAULT_TREND_GENRES])}
              >
                Default 4
              </button>
              <button
                type="button"
                className="quiet"
                onClick={() => setDraftGenres([])}
              >
                All genres (clear)
              </button>
            </div>
            <div className="chip-group">
              {GENRES.map(genre => (
                <Chip
                  key={genre}
                  selected={draftGenres.includes(genre)}
                  onClick={() => toggleGenre(genre)}
                >
                  {genre}
                </Chip>
              ))}
            </div>
          </fieldset>
        )}

        {validationError && (
          <p className="notice error" role="alert">{validationError}</p>
        )}
      </form>

      <Status state={state} empty="No rating activity found for the selected genres and years.">
        {rows => {
          if (!rows.length) return null
          const pivoted = pivotTrendRows(rows, applied.genres)
          return (
            <>
              <TrendChart
                rows={pivoted.rows}
                xKey="year"
                series={pivoted.series}
                label="Genre demand trend by calendar year"
              />
              <p className="muted panel-note">
                Missing calendar years are shown as line breaks. YoY growth is reported only when
                the immediately preceding calendar year also has ratings.
              </p>
              <details className="insights-details">
                <summary>View yearly breakdown table ({rows.length} rows)</summary>
                <DataTable rows={rows} columns={TABLE_COLUMNS} />
              </details>
            </>
          )
        }}
      </Status>
    </section>
  )
}
