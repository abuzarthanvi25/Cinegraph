import { useEffect, useId, useRef, useState } from 'react'
import { Link, useLocation, useSearchParams } from 'react-router-dom'
import { getMovies } from '../api/catalogue'
import { deleteMovie } from '../api/admin'
import { GENRES, PAGE_SIZE } from '../constants'
import { DataTable, Modal, Pager, Status, useLoad } from '../components/Shared'
import AdminLayout from '../components/AdminLayout'
import SearchInput from '../components/SearchInput'
import { fmt, initials, toPage } from '../components/format'

const SORTS = [
  ['popular', 'Most rated'],
  ['rating', 'Highest rated'],
  ['year', 'Newest'],
  ['title', 'Title A–Z'],
]

const FILTER_KEYS = ['q', 'genre', 'yearFrom', 'yearTo', 'minRatings']
const MIN_YEAR = 1800
const MAX_YEAR = 2100
const BADGE_PALETTE = ['#553c88', '#254d80', '#85364a', '#19666a', '#245f4d', '#444a2d']

function parseStrictInt(raw) {
  const trimmed = String(raw ?? '').trim()
  if (!trimmed) return null
  if (!/^-?\d+$/.test(trimmed)) return Number.NaN
  return Number.parseInt(trimmed, 10)
}

function validateFilters(draft) {
  const yearFrom = parseStrictInt(draft.yearFrom)
  const yearTo = parseStrictInt(draft.yearTo)
  const minRatings = parseStrictInt(draft.minRatings)

  if (Number.isNaN(yearFrom) || (yearFrom !== null && (yearFrom < MIN_YEAR || yearFrom > MAX_YEAR))) {
    return `Year from must be between ${MIN_YEAR} and ${MAX_YEAR}.`
  }
  if (Number.isNaN(yearTo) || (yearTo !== null && (yearTo < MIN_YEAR || yearTo > MAX_YEAR))) {
    return `Year to must be between ${MIN_YEAR} and ${MAX_YEAR}.`
  }
  if (yearFrom !== null && yearTo !== null && yearFrom > yearTo) {
    return 'Year from cannot be after year to.'
  }
  if (Number.isNaN(minRatings) || (minRatings !== null && minRatings < 0)) {
    return 'Minimum ratings must be 0 or greater.'
  }
  return ''
}

function badgeColor(title = '') {
  const seed = [...title].reduce((sum, char) => sum + char.codePointAt(0), 0)
  return BADGE_PALETTE[seed % BADGE_PALETTE.length]
}

function matchesDeleteConfirmation(typed, movieTitle) {
  const expected = String(movieTitle ?? '').trim()
  return expected.length > 0 && typed.trim() === expected
}

// Keyed by URL query string in the parent so browser back/forward resets draft inputs cleanly.
function MovieFilterBar({ initial, sort, hasFilters, onApply, onClearSearch, onSort, onReset }) {
  const [draft, setDraft] = useState(initial)
  const [filterError, setFilterError] = useState('')

  const genreId = useId()
  const yearFromId = useId()
  const yearToId = useId()
  const minRatingsId = useId()
  const sortId = useId()

  function submit(event) {
    event.preventDefault()
    const error = validateFilters(draft)
    if (error) {
      setFilterError(error)
      return
    }
    setFilterError('')
    onApply(draft)
  }

  return (
    <>
      <form className="admin-filter-bar" onSubmit={submit} noValidate>
        <div className="admin-filter-search">
          <SearchInput
            value={draft.q}
            onChange={value => setDraft(prev => ({ ...prev, q: value }))}
            onClear={() => {
              setDraft(prev => ({ ...prev, q: '' }))
              onClearSearch()
            }}
            label="Search movie titles"
            placeholder="Search titles"
          />
        </div>

        <label className="admin-filter-field" htmlFor={genreId}>
          <span>Genre</span>
          <select
            id={genreId}
            value={draft.genre}
            onChange={event => setDraft(prev => ({ ...prev, genre: event.target.value }))}
          >
            <option value="">All genres</option>
            {GENRES.map(genre => <option key={genre} value={genre}>{genre}</option>)}
          </select>
        </label>

        <label className="admin-filter-field admin-filter-compact" htmlFor={yearFromId}>
          <span>Year from</span>
          <input
            id={yearFromId}
            type="number"
            min={MIN_YEAR}
            max={MAX_YEAR}
            placeholder="1990"
            value={draft.yearFrom}
            onChange={event => setDraft(prev => ({ ...prev, yearFrom: event.target.value }))}
          />
        </label>

        <label className="admin-filter-field admin-filter-compact" htmlFor={yearToId}>
          <span>Year to</span>
          <input
            id={yearToId}
            type="number"
            min={MIN_YEAR}
            max={MAX_YEAR}
            placeholder="2026"
            value={draft.yearTo}
            onChange={event => setDraft(prev => ({ ...prev, yearTo: event.target.value }))}
          />
        </label>

        <label className="admin-filter-field admin-filter-compact" htmlFor={minRatingsId}>
          <span>Min ratings</span>
          <input
            id={minRatingsId}
            type="number"
            min="0"
            placeholder="0"
            value={draft.minRatings}
            onChange={event => setDraft(prev => ({ ...prev, minRatings: event.target.value }))}
          />
        </label>

        <label className="admin-filter-field" htmlFor={sortId}>
          <span>Sort</span>
          <select id={sortId} value={sort} onChange={event => onSort(event.target.value)}>
            {SORTS.map(([value, label]) => <option key={value} value={value}>{label}</option>)}
          </select>
        </label>

        <div className="admin-filter-actions">
          <button type="submit">Apply</button>
          {hasFilters && (
            <button type="button" className="secondary" onClick={onReset}>
              Reset
            </button>
          )}
        </div>
      </form>

      {filterError && <p className="notice error" role="alert">{filterError}</p>}
    </>
  )
}

export default function AdminMoviesPage() {
  const location = useLocation()
  const [params, setParams] = useSearchParams()

  const appliedFilters = Object.fromEntries(FILTER_KEYS.map(key => [key, params.get(key) ?? '']))
  const sort = params.get('sort') ?? 'popular'
  const page = toPage(params.get('page'))
  const paramKey = params.toString()

  const [localFeedback, setLocalFeedback] = useState(null)
  const [dismissedRouteKey, setDismissedRouteKey] = useState(null)

  const [deleteTarget, setDeleteTarget] = useState(null)
  const [confirmTitle, setConfirmTitle] = useState('')
  const [deleteError, setDeleteError] = useState('')
  const [deleting, setDeleting] = useState(false)
  const deletingLock = useRef(false)
  const deleteAbortRef = useRef(null)

  const confirmInputId = useId()

  useEffect(() => () => {
    deleteAbortRef.current?.abort()
  }, [])

  // useLoad discards stale responses whenever URL filters, sort, or page change.
  const moviesState = useLoad(
    () => getMovies({ ...appliedFilters, sort, page, size: PAGE_SIZE }),
    [paramKey],
  )

  const routeFeedback = location.key !== dismissedRouteKey
    ? location.state?.adminFeedback ?? null
    : null
  const feedback = localFeedback ?? routeFeedback

  function dismissFeedback() {
    setLocalFeedback(null)
    setDismissedRouteKey(location.key)
  }

  function updateParams(changes) {
    const next = new URLSearchParams(params)
    for (const [key, value] of Object.entries(changes)) {
      const text = value == null ? '' : String(value).trim()
      if (text === '') next.delete(key)
      else next.set(key, text)
    }
    if (!('page' in changes)) next.delete('page')
    setParams(next)
  }

  function openDeleteModal(movie) {
    if (deletingLock.current) return
    setDeleteTarget(movie)
    setConfirmTitle('')
    setDeleteError('')
  }

  function closeDeleteModal() {
    if (deletingLock.current) return
    setDeleteTarget(null)
    setConfirmTitle('')
    setDeleteError('')
  }

  async function confirmDelete(event) {
    event.preventDefault()
    if (!deleteTarget || deletingLock.current) return
    if (!matchesDeleteConfirmation(confirmTitle, deleteTarget.title)) return

    deletingLock.current = true
    setDeleting(true)
    setDeleteError('')

    const controller = new AbortController()
    deleteAbortRef.current = controller
    const target = deleteTarget
    const wasLastItemOnLaterPage = Array.isArray(moviesState.data)
      && moviesState.data.length === 1
      && page > 0

    try {
      const result = await deleteMovie(target.id, { signal: controller.signal })
      if (controller.signal.aborted) return

      setDeleteTarget(null)
      setConfirmTitle('')
      setLocalFeedback({
        action: 'deleted',
        title: target.title,
        graphPending: Boolean(result?.graphPending),
      })

      if (wasLastItemOnLaterPage) {
        updateParams({ page: page - 1 || '' })
      } else {
        moviesState.reload()
      }
    } catch (error) {
      if (controller.signal.aborted) return
      setDeleteError(error?.message || 'Could not delete movie.')
    } finally {
      deletingLock.current = false
      if (deleteAbortRef.current === controller) {
        deleteAbortRef.current = null
      }
      if (!controller.signal.aborted) {
        setDeleting(false)
      }
    }
  }

  const expectedConfirmTitle = deleteTarget ? deleteTarget.title.trim() : ''
  const confirmReady = deleteTarget
    ? matchesDeleteConfirmation(confirmTitle, deleteTarget.title)
    : false

  const columns = [
    ['id', 'ID', value => <span className="admin-mono">{value}</span>],
    [
      'title',
      'Movie',
      (title, movie) => (
        <div className="admin-movie-cell">
          <span
            className="admin-movie-badge"
            style={{ background: badgeColor(title) }}
            aria-hidden="true"
          >
            {initials(title)}
          </span>
          <div>
            <Link className="admin-movie-title" to={`/movies/${movie.id}`}>{title}</Link>
            <div className="muted admin-movie-genres">
              {movie.genres?.length ? movie.genres.join(' · ') : 'No genres'}
            </div>
          </div>
        </div>
      ),
    ],
    ['releaseYear', 'Year', value => value ?? '—'],
    ['runtimeMinutes', 'Runtime', value => (value != null ? `${value} min` : '—')],
    ['ratingStats', 'Ratings', stats => fmt(stats?.count ?? 0)],
    [
      'ratingStats',
      'Avg',
      stats => (stats?.avg != null ? (
        <span className="admin-rating-avg">
          <span className="star-filled" aria-hidden="true">★</span> {stats.avg.toFixed(2)}
        </span>
      ) : '—'),
    ],
    ['imdbRating', 'IMDb', value => (value != null ? value.toFixed(1) : '—')],
    ['imdbVotes', 'IMDb votes', value => fmt(value)],
    [
      'id',
      'Actions',
      (id, movie) => (
        <div className="admin-row-actions">
          <Link
            className="button secondary admin-row-btn"
            to={`/admin/movies/${id}`}
            aria-label={`Edit ${movie.title}`}
          >
            Edit
          </Link>
          <button
            type="button"
            className="secondary danger-text admin-row-btn"
            onClick={() => openDeleteModal(movie)}
            disabled={deleting}
            aria-label={`Delete ${movie.title}`}
          >
            Delete
          </button>
        </div>
      ),
    ],
  ]

  const hasFilters = FILTER_KEYS.some(key => Boolean(appliedFilters[key]))

  return (
    <AdminLayout
      title="Movies"
      crumbs={[{ label: 'Admin', to: '/admin' }, { label: 'Movies' }]}
      action={<Link className="button" to="/admin/movies/new">+ New movie</Link>}
    >
      {feedback && (
        <div
          className={`notice ${feedback.graphPending ? 'warn' : 'success'} admin-feedback`}
          role="status"
        >
          <span>
            <strong>{feedback.title}</strong>{' '}
            {feedback.graphPending
              ? `${feedback.action} in the catalogue. Graph update pending; it will retry automatically. `
              : `${feedback.action}. The catalogue and the graph are both up to date.`}
            {feedback.graphPending && (
              <Link to="/admin/operations">Follow it in Operations</Link>
            )}
          </span>
          <button
            type="button"
            className="quiet"
            onClick={dismissFeedback}
            aria-label="Dismiss notification"
          >
            ×
          </button>
        </div>
      )}

      <div className="panel admin-table-panel">
        <MovieFilterBar
          key={paramKey}
          initial={appliedFilters}
          sort={sort}
          hasFilters={hasFilters}
          onApply={updateParams}
          onClearSearch={() => {
            if (appliedFilters.q) updateParams({ q: '' })
          }}
          onSort={nextSort => updateParams({ sort: nextSort })}
          onReset={() => setParams(sort === 'popular' ? {} : { sort })}
        />

        <Status state={moviesState} empty="No movies match these filters.">
          {movies => (
            <>
              {movies.length > 0 && <DataTable rows={movies} columns={columns} />}
              <Pager
                page={page}
                setPage={nextPage => updateParams({ page: nextPage || '' })}
                length={movies.length}
                size={PAGE_SIZE}
              />
            </>
          )}
        </Status>
      </div>

      <Modal
        open={Boolean(deleteTarget)}
        title={deleteTarget ? `Delete “${deleteTarget.title}”?` : 'Delete movie'}
        onClose={closeDeleteModal}
        actions={(
          <>
            <button
              type="button"
              className="secondary"
              onClick={closeDeleteModal}
              disabled={deleting}
            >
              Cancel
            </button>
            <button
              type="submit"
              form="admin-delete-movie-form"
              className="danger"
              disabled={!confirmReady || deleting}
            >
              {deleting ? 'Deleting…' : 'Delete movie'}
            </button>
          </>
        )}
      >
        {deleteTarget && (
          <form id="admin-delete-movie-form" className="admin-delete-body" onSubmit={confirmDelete}>
            <p className="muted">Movie ID {deleteTarget.id}</p>
            <p>This removes the movie and everything that depends on it:</p>
            <ul className="admin-delete-impact">
              <li>
                <strong>{fmt(deleteTarget.ratingStats?.count ?? 0)} ratings</strong> from viewers and users
                (removed in bounded batches)
              </li>
              <li>Its place in watchlists, recommendations and “viewers also liked”</li>
              <li>Its cast, director and known-for links</li>
            </ul>

            <label className="admin-confirm-label" htmlFor={confirmInputId}>
              Type <strong>{expectedConfirmTitle}</strong> to confirm
              <input
                id={confirmInputId}
                type="text"
                autoComplete="off"
                placeholder={expectedConfirmTitle}
                value={confirmTitle}
                onChange={event => setConfirmTitle(event.target.value)}
                disabled={deleting}
              />
            </label>

            <p className="danger-text admin-delete-warning">This cannot be undone.</p>

            {deleteError && <p className="notice error" role="alert">{deleteError}</p>}
          </form>
        )}
      </Modal>
    </AdminLayout>
  )
}
