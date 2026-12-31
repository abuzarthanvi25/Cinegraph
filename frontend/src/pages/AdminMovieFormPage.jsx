import { useEffect, useId, useRef, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { getMovie, getPeople } from '../api/catalogue'
import { createMovie, updateMovie } from '../api/admin'
import { GENRES } from '../constants'
import { Chip, Status, useLoad } from '../components/Shared'
import AdminLayout from '../components/AdminLayout'
import SearchInput from '../components/SearchInput'
import { fmt, initials, lifespan } from '../components/format'

const MIN_YEAR = 1800
const MAX_YEAR = 2100
const MAX_TEXT_LENGTH = 500
const IMDB_ID_PATTERN = /^tt[0-9]{7,}$/
const ROLE_TYPES = ['ACTOR', 'DIRECTOR']
const PEOPLE_SEARCH_DELAY_MS = 250
const PEOPLE_SEARCH_LIMIT = 8

function parseStrictInt(raw) {
  const trimmed = String(raw ?? '').trim()
  if (!trimmed) return null
  if (!/^-?\d+$/.test(trimmed)) return Number.NaN
  return Number.parseInt(trimmed, 10)
}

function parseStrictDecimal(raw) {
  const trimmed = String(raw ?? '').trim()
  if (!trimmed) return null
  const value = Number(trimmed)
  return Number.isFinite(value) ? value : Number.NaN
}

function initialFormState(movie) {
  if (!movie) {
    return {
      title: '',
      releaseYear: '',
      runtimeMinutes: '',
      imdbId: '',
      imdbRating: '',
      imdbVotes: '',
      genres: [],
      movieRoles: [],
    }
  }
  return {
    title: movie.title ?? '',
    releaseYear: movie.releaseYear != null ? String(movie.releaseYear) : '',
    runtimeMinutes: movie.runtimeMinutes != null ? String(movie.runtimeMinutes) : '',
    imdbId: movie.imdbId ?? '',
    imdbRating: movie.imdbRating != null ? String(movie.imdbRating) : '',
    imdbVotes: movie.imdbVotes != null ? String(movie.imdbVotes) : '',
    genres: Array.isArray(movie.genres) ? [...movie.genres] : [],
    movieRoles: Array.isArray(movie.movieRoles)
      ? movie.movieRoles.map(role => ({
        personId: role.personId,
        name: role.name || role.personId,
        roleType: ROLE_TYPES.includes(role.roleType) ? role.roleType : 'ACTOR',
      }))
      : [],
  }
}

function buildMoviePayload(form) {
  const title = form.title.trim()
  if (!title || title.length > MAX_TEXT_LENGTH) {
    return { error: `Title is required and must be at most ${MAX_TEXT_LENGTH} characters.` }
  }

  const releaseYear = parseStrictInt(form.releaseYear)
  if (Number.isNaN(releaseYear) || (releaseYear !== null && (releaseYear < MIN_YEAR || releaseYear > MAX_YEAR))) {
    return { error: `Release year must be between ${MIN_YEAR} and ${MAX_YEAR}.` }
  }

  const runtimeMinutes = parseStrictInt(form.runtimeMinutes)
  if (Number.isNaN(runtimeMinutes) || (runtimeMinutes !== null && runtimeMinutes < 1)) {
    return { error: 'Runtime must be at least 1 minute.' }
  }

  const imdbIdRaw = form.imdbId.trim()
  if (imdbIdRaw && !IMDB_ID_PATTERN.test(imdbIdRaw)) {
    return { error: 'IMDb ID must start with "tt" followed by at least 7 digits (e.g. tt0114709).' }
  }

  const imdbRating = parseStrictDecimal(form.imdbRating)
  if (Number.isNaN(imdbRating) || (imdbRating !== null && (imdbRating < 1.0 || imdbRating > 10.0))) {
    return { error: 'IMDb rating must be between 1.0 and 10.0.' }
  }

  const imdbVotes = parseStrictInt(form.imdbVotes)
  if (Number.isNaN(imdbVotes) || (imdbVotes !== null && imdbVotes < 0)) {
    return { error: 'IMDb votes must be 0 or greater.' }
  }

  const seenRoles = new Set()
  const movieRoles = []
  for (const role of form.movieRoles) {
    if (!role.personId || !ROLE_TYPES.includes(role.roleType)) {
      return { error: 'Every cast or director credit must have a valid person and role.' }
    }
    const key = `${role.personId}:${role.roleType}`
    if (seenRoles.has(key)) {
      return { error: `Duplicate credit for ${role.name} (${role.roleType}).` }
    }
    seenRoles.add(key)
    movieRoles.push({ personId: role.personId, roleType: role.roleType })
  }

  const genres = [...new Set(form.genres.map(genre => genre.trim()).filter(Boolean))].sort()

  return {
    payload: {
      title,
      releaseYear,
      runtimeMinutes,
      genres,
      imdbId: imdbIdRaw || null,
      imdbRating,
      imdbVotes,
      movieRoles,
    },
  }
}

function MovieFormBody({ isCreate, initialMovie }) {
  const navigate = useNavigate()
  const [form, setForm] = useState(() => initialFormState(initialMovie))
  const [genreChoice, setGenreChoice] = useState('')
  const [roleError, setRoleError] = useState('')
  const [submitError, setSubmitError] = useState('')
  const [submitting, setSubmitting] = useState(false)

  // People search picker state (debounced + sequence-guarded against stale responses).
  const [personQuery, setPersonQuery] = useState('')
  const [pickerRole, setPickerRole] = useState('ACTOR')
  const [searchState, setSearchState] = useState({
    query: '',
    loading: false,
    error: '',
    results: [],
  })

  const submittingLock = useRef(false)
  const submitAbortRef = useRef(null)
  const searchSeqRef = useRef(0)

  const titleId = useId()
  const yearId = useId()
  const runtimeId = useId()
  const imdbIdField = useId()
  const imdbRatingId = useId()
  const imdbVotesId = useId()
  const genreSelectId = useId()
  const pickerRoleId = useId()

  useEffect(() => () => {
    submitAbortRef.current?.abort()
  }, [])

  const trimmedPersonQuery = personQuery.trim()

  useEffect(() => {
    if (!trimmedPersonQuery) {
      searchSeqRef.current += 1
      return undefined
    }

    let cancelled = false
    const requestSeq = searchSeqRef.current + 1
    searchSeqRef.current = requestSeq

    const timer = setTimeout(() => {
      if (cancelled || searchSeqRef.current !== requestSeq) return
      setSearchState(prev => ({ ...prev, query: trimmedPersonQuery, loading: true, error: '' }))

      getPeople({ q: trimmedPersonQuery, page: 0, size: PEOPLE_SEARCH_LIMIT })
        .then(people => {
          if (cancelled || searchSeqRef.current !== requestSeq) return
          setSearchState({
            query: trimmedPersonQuery,
            loading: false,
            error: '',
            results: Array.isArray(people) ? people : [],
          })
        })
        .catch(error => {
          if (cancelled || searchSeqRef.current !== requestSeq) return
          setSearchState({
            query: trimmedPersonQuery,
            loading: false,
            error: error?.message || 'Could not search people.',
            results: [],
          })
        })
    }, PEOPLE_SEARCH_DELAY_MS)

    return () => {
      cancelled = true
      clearTimeout(timer)
    }
  }, [trimmedPersonQuery])

  const availableGenres = GENRES.filter(genre => !form.genres.includes(genre))

  function addGenre(nextGenre) {
    if (!nextGenre || form.genres.includes(nextGenre)) return
    setForm(prev => ({ ...prev, genres: [...prev.genres, nextGenre] }))
    setGenreChoice('')
  }

  function removeGenre(target) {
    setForm(prev => ({ ...prev, genres: prev.genres.filter(genre => genre !== target) }))
  }

  function hasRole(personId, roleType, skipIndex = -1) {
    return form.movieRoles.some(
      (role, index) => index !== skipIndex && role.personId === personId && role.roleType === roleType,
    )
  }

  function addPersonCredit(person) {
    setRoleError('')
    if (hasRole(person.id, pickerRole)) {
      setRoleError(`${person.name} is already listed as ${pickerRole}.`)
      return
    }
    setForm(prev => ({
      ...prev,
      movieRoles: [
        ...prev.movieRoles,
        { personId: person.id, name: person.name, roleType: pickerRole },
      ],
    }))
  }

  function changeCreditRole(index, nextRoleType) {
    const current = form.movieRoles[index]
    if (!current || current.roleType === nextRoleType) return
    if (hasRole(current.personId, nextRoleType, index)) {
      setRoleError(`${current.name} is already listed as ${nextRoleType}.`)
      return
    }
    setRoleError('')
    setForm(prev => ({
      ...prev,
      movieRoles: prev.movieRoles.map((role, idx) => (
        idx === index ? { ...role, roleType: nextRoleType } : role
      )),
    }))
  }

  function moveCredit(index, delta) {
    const target = index + delta
    if (target < 0 || target >= form.movieRoles.length) return
    setForm(prev => {
      const next = [...prev.movieRoles]
      const [moved] = next.splice(index, 1)
      next.splice(target, 0, moved)
      return { ...prev, movieRoles: next }
    })
  }

  function removeCredit(index) {
    setRoleError('')
    setForm(prev => ({
      ...prev,
      movieRoles: prev.movieRoles.filter((_, idx) => idx !== index),
    }))
  }

  async function handleSubmit(event) {
    event.preventDefault()
    if (submittingLock.current) return

    const { payload, error } = buildMoviePayload(form)
    if (error) {
      setSubmitError(error)
      return
    }

    submittingLock.current = true
    setSubmitting(true)
    setSubmitError('')

    const controller = new AbortController()
    submitAbortRef.current = controller

    try {
      const result = isCreate
        ? await createMovie(payload, { signal: controller.signal })
        : await updateMovie(initialMovie.id, payload, { signal: controller.signal })

      if (controller.signal.aborted) return

      navigate('/admin', {
        state: {
          adminFeedback: {
            action: isCreate ? 'created' : 'saved',
            title: result?.movie?.title ?? payload.title,
            graphPending: Boolean(result?.graphPending),
          },
        },
      })
    } catch (failure) {
      if (controller.signal.aborted) return
      setSubmitError(failure?.message || 'Could not save movie.')
    } finally {
      submittingLock.current = false
      if (submitAbortRef.current === controller) {
        submitAbortRef.current = null
      }
      if (!controller.signal.aborted) {
        setSubmitting(false)
      }
    }
  }

  const activeSearch = trimmedPersonQuery && searchState.query === trimmedPersonQuery
    ? searchState
    : null
  const searchPending = Boolean(trimmedPersonQuery) && (!activeSearch || activeSearch.loading)
  const ratingCount = initialMovie?.ratingStats?.count ?? 0

  return (
    <form className="admin-form-grid" onSubmit={handleSubmit} noValidate>
      <div className="admin-form-main">
        <section className="panel admin-form-section">
          <div className="section-title">
            <h2>Details</h2>
            <span className="muted">Title is required</span>
          </div>

          <div className="admin-field-row admin-field-row-primary">
            <label htmlFor={titleId}>
              Title *
              <input
                id={titleId}
                type="text"
                maxLength={MAX_TEXT_LENGTH}
                required
                placeholder="e.g. Glasshouse Summer (2024)"
                value={form.title}
                onChange={event => setForm(prev => ({ ...prev, title: event.target.value }))}
                disabled={submitting}
              />
            </label>

            <label htmlFor={yearId}>
              Release year
              <input
                id={yearId}
                type="number"
                min={MIN_YEAR}
                max={MAX_YEAR}
                placeholder="2024"
                value={form.releaseYear}
                onChange={event => setForm(prev => ({ ...prev, releaseYear: event.target.value }))}
                disabled={submitting}
              />
            </label>

            <label htmlFor={runtimeId}>
              Runtime (min)
              <input
                id={runtimeId}
                type="number"
                min="1"
                placeholder="108"
                value={form.runtimeMinutes}
                onChange={event => setForm(prev => ({ ...prev, runtimeMinutes: event.target.value }))}
                disabled={submitting}
              />
            </label>
          </div>

          <div className="admin-field-row admin-field-row-imdb">
            <label htmlFor={imdbIdField}>
              IMDb ID
              <input
                id={imdbIdField}
                type="text"
                placeholder="tt5512840"
                value={form.imdbId}
                onChange={event => setForm(prev => ({ ...prev, imdbId: event.target.value }))}
                disabled={submitting}
              />
            </label>

            <label htmlFor={imdbRatingId}>
              IMDb rating (1–10)
              <input
                id={imdbRatingId}
                type="number"
                min="1"
                max="10"
                step="0.1"
                placeholder="7.8"
                value={form.imdbRating}
                onChange={event => setForm(prev => ({ ...prev, imdbRating: event.target.value }))}
                disabled={submitting}
              />
            </label>

            <label htmlFor={imdbVotesId}>
              IMDb votes
              <input
                id={imdbVotesId}
                type="number"
                min="0"
                placeholder="1500"
                value={form.imdbVotes}
                onChange={event => setForm(prev => ({ ...prev, imdbVotes: event.target.value }))}
                disabled={submitting}
              />
            </label>
          </div>

          <div className="admin-genres-editor">
            <label htmlFor={genreSelectId}>
              Genres
              <div className="admin-genre-add-row">
                <select
                  id={genreSelectId}
                  value={genreChoice}
                  onChange={event => {
                    setGenreChoice(event.target.value)
                    addGenre(event.target.value)
                  }}
                  disabled={submitting || availableGenres.length === 0}
                >
                  <option value="">
                    {availableGenres.length ? 'Add genre…' : 'All genres selected'}
                  </option>
                  {availableGenres.map(genre => (
                    <option key={genre} value={genre}>{genre}</option>
                  ))}
                </select>
              </div>
            </label>

            <div className="admin-genre-chips">
              {form.genres.length > 0 ? (
                form.genres.map(genre => (
                  <Chip key={genre} onRemove={() => removeGenre(genre)}>{genre}</Chip>
                ))
              ) : (
                <span className="muted">No genres selected yet.</span>
              )}
            </div>
          </div>
        </section>

        <section className="panel admin-form-section">
          <div className="section-title">
            <div>
              <h2>Cast and directors</h2>
              <p className="muted">Shown on the movie page in this order.</p>
            </div>
            <span className="muted">{form.movieRoles.length} credits</span>
          </div>

          {form.movieRoles.length > 0 ? (
            <ul className="admin-credits-list">
              {form.movieRoles.map((role, index) => (
                <li key={`${role.personId}-${role.roleType}`} className="admin-credit-row">
                  <div className="admin-credit-person">
                    <span className="admin-person-avatar" aria-hidden="true">
                      {initials(role.name)}
                    </span>
                    <div>
                      <strong>{role.name}</strong>
                      <span className="muted admin-mono">{role.personId}</span>
                    </div>
                  </div>

                  <div className="admin-credit-controls">
                    <select
                      aria-label={`Role for ${role.name}`}
                      value={role.roleType}
                      onChange={event => changeCreditRole(index, event.target.value)}
                      disabled={submitting}
                    >
                      {ROLE_TYPES.map(type => <option key={type} value={type}>{type}</option>)}
                    </select>

                    <button
                      type="button"
                      className="secondary admin-order-btn"
                      onClick={() => moveCredit(index, -1)}
                      disabled={submitting || index === 0}
                      aria-label={`Move ${role.name} up`}
                    >
                      ↑
                    </button>
                    <button
                      type="button"
                      className="secondary admin-order-btn"
                      onClick={() => moveCredit(index, 1)}
                      disabled={submitting || index === form.movieRoles.length - 1}
                      aria-label={`Move ${role.name} down`}
                    >
                      ↓
                    </button>
                    <button
                      type="button"
                      className="quiet danger-text"
                      onClick={() => removeCredit(index)}
                      disabled={submitting}
                      aria-label={`Remove ${role.name} (${role.roleType})`}
                    >
                      ×
                    </button>
                  </div>
                </li>
              ))}
            </ul>
          ) : (
            <p className="muted">No cast or directors attached yet. Search below to add credits.</p>
          )}

          {roleError && <p className="notice error" role="alert">{roleError}</p>}

          <div className="admin-person-picker">
            <div className="admin-picker-controls">
              <SearchInput
                value={personQuery}
                onChange={setPersonQuery}
                onClear={() => setPersonQuery('')}
                label="Search people to add to cast or directors"
                placeholder="Search person by name (e.g. Hanks)"
              />
              <label className="admin-picker-role" htmlFor={pickerRoleId}>
                <span>Add as</span>
                <select
                  id={pickerRoleId}
                  value={pickerRole}
                  onChange={event => setPickerRole(event.target.value)}
                  disabled={submitting}
                >
                  {ROLE_TYPES.map(type => <option key={type} value={type}>{type}</option>)}
                </select>
              </label>
            </div>

            {trimmedPersonQuery && (
              <div className="admin-picker-results" role="region" aria-label="Person search results">
                {searchPending && <p className="muted">Searching people…</p>}
                {!searchPending && activeSearch?.error && (
                  <p className="notice error" role="alert">{activeSearch.error}</p>
                )}
                {!searchPending && activeSearch && !activeSearch.error && activeSearch.results.length === 0 && (
                  <p className="muted">No people matched “{trimmedPersonQuery}”.</p>
                )}
                {!searchPending && activeSearch && !activeSearch.error && activeSearch.results.length > 0 && (
                  <ul className="admin-picker-list">
                    {activeSearch.results.map(person => {
                      const alreadyAdded = hasRole(person.id, pickerRole)
                      const years = lifespan(person)
                      return (
                        <li key={person.id} className="admin-picker-item">
                          <div className="admin-credit-person">
                            <span className="admin-person-avatar" aria-hidden="true">
                              {initials(person.name)}
                            </span>
                            <div>
                              <strong>{person.name}</strong>
                              <span className="muted">
                                {person.id}{years ? ` · ${years}` : ''}
                              </span>
                            </div>
                          </div>
                          <button
                            type="button"
                            className="secondary admin-row-btn"
                            disabled={submitting || alreadyAdded}
                            onClick={() => addPersonCredit(person)}
                          >
                            {alreadyAdded ? `Added (${pickerRole})` : `+ Add as ${pickerRole}`}
                          </button>
                        </li>
                      )
                    })}
                  </ul>
                )}
              </div>
            )}
          </div>
        </section>

        {submitError && <p className="notice error" role="alert">{submitError}</p>}

        <div className="admin-form-actions">
          <Link className="button secondary" to="/admin">Cancel</Link>
          <button type="submit" disabled={submitting}>
            {submitting
              ? (isCreate ? 'Creating…' : 'Saving…')
              : (isCreate ? '+ Create movie' : 'Save changes')}
          </button>
        </div>
      </div>

      <aside className="admin-form-aside">
        {isCreate ? (
          <>
            <div className="panel admin-aside-card">
              <h3>When you create the movie</h3>
              <ol className="admin-steps-list">
                <li>Saved to MongoDB with majority write confirmation.</li>
                <li>Queued for Neo4j with its cast and director relationships.</li>
                <li>If the graph is unreachable, sync retries automatically in Operations.</li>
              </ol>
            </div>
            <div className="panel admin-aside-card">
              <h3>Filled in later</h3>
              <p className="muted">
                Viewer rating stats start at 0 ratings. IMDb rating and votes can be entered now
                or updated later via the IMDb refresh in Operations.
              </p>
            </div>
          </>
        ) : (
          <>
            <div className="panel admin-aside-card">
              <div className="section-title">
                <h3>Audience data</h3>
                <span className="muted">read-only</span>
              </div>
              <dl className="admin-stat-list">
                <div>
                  <dt>Viewer rating</dt>
                  <dd>
                    {initialMovie.ratingStats?.avg != null
                      ? `★ ${initialMovie.ratingStats.avg.toFixed(2)}`
                      : '—'}
                  </dd>
                </div>
                <div>
                  <dt>Ratings</dt>
                  <dd>{fmt(ratingCount)}</dd>
                </div>
                <div>
                  <dt>IMDb rating</dt>
                  <dd>{initialMovie.imdbRating != null ? initialMovie.imdbRating.toFixed(1) : '—'}</dd>
                </div>
                <div>
                  <dt>IMDb votes</dt>
                  <dd>{fmt(initialMovie.imdbVotes)}</dd>
                </div>
              </dl>
            </div>

            {ratingCount > 0 && (
              <div className="notice admin-aside-note">
                Title or genre edits propagate to this movie’s{' '}
                <strong>{fmt(ratingCount)} ratings</strong> in bounded background batches.
              </div>
            )}
          </>
        )}
      </aside>
    </form>
  )
}

function EditMovieLoader({ movieId }) {
  const movieState = useLoad(() => getMovie(movieId), [movieId])

  return (
    <AdminLayout
      title="Edit movie"
      subtitle={movieState.data ? `Movie ID ${movieState.data.id}` : `Movie ID ${movieId}`}
      crumbs={[
        { label: 'Admin', to: '/admin' },
        { label: 'Movies', to: '/admin' },
        { label: movieState.data?.title ?? `Movie ${movieId}` },
      ]}
      action={movieState.data && (
        <Link className="button secondary" to={`/movies/${movieState.data.id}`}>
          View public page
        </Link>
      )}
    >
      <Status state={movieState} empty="Movie not found.">
        {movie => movie && (
          <MovieFormBody key={`edit-${movie.id}`} isCreate={false} initialMovie={movie} />
        )}
      </Status>
    </AdminLayout>
  )
}

export default function AdminMovieFormPage() {
  const { id: rawId } = useParams()
  const isCreate = !rawId || rawId === 'new'

  if (isCreate) {
    return (
      <AdminLayout
        title="New movie"
        crumbs={[
          { label: 'Admin', to: '/admin' },
          { label: 'Movies', to: '/admin' },
          { label: 'New movie' },
        ]}
      >
        <MovieFormBody key="create" isCreate initialMovie={null} />
      </AdminLayout>
    )
  }

  const parsedId = /^\d+$/.test(rawId) ? Number.parseInt(rawId, 10) : Number.NaN
  if (!Number.isInteger(parsedId) || parsedId <= 0) {
    return (
      <AdminLayout
        title="Edit movie"
        crumbs={[
          { label: 'Admin', to: '/admin' },
          { label: 'Movies', to: '/admin' },
          { label: 'Invalid ID' },
        ]}
      >
        <div className="notice error" role="alert">
          Invalid movie ID “{rawId}”. <Link to="/admin">Back to Movies</Link>
        </div>
      </AdminLayout>
    )
  }

  return <EditMovieLoader movieId={parsedId} />
}
