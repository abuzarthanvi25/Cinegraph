import { useEffect, useId, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import {
  editPerson,
  getAdminHealth,
  refreshImdb,
  removeRating,
  updateUserRole,
} from '../api/admin'
import { getPeople, getPerson } from '../api/catalogue'
import { Modal, StatTile } from '../components/Shared'
import AdminLayout from '../components/AdminLayout'
import SearchInput from '../components/SearchInput'
import { fmt, initials, lifespan } from '../components/format'

const MIN_YEAR = 1800
const MAX_YEAR = 2100
const MAX_TEXT_LENGTH = 500
const ASSIGNABLE_ROLES = ['USER', 'ANALYST']
const RATING_ID_PATTERN = /^[^:\s]+:\d+$/
const PEOPLE_SEARCH_DELAY_MS = 250
const PEOPLE_SEARCH_LIMIT = 6

function parseStrictInt(raw) {
  const trimmed = String(raw ?? '').trim()
  if (!trimmed) return null
  if (!/^-?\d+$/.test(trimmed)) return Number.NaN
  return Number.parseInt(trimmed, 10)
}

function validatePersonForm(form) {
  const name = form.name.trim()
  if (!name || name.length > MAX_TEXT_LENGTH) {
    return { error: `Name is required and must be at most ${MAX_TEXT_LENGTH} characters.` }
  }
  const birthYear = parseStrictInt(form.birthYear)
  if (Number.isNaN(birthYear) || (birthYear !== null && (birthYear < MIN_YEAR || birthYear > MAX_YEAR))) {
    return { error: `Birth year must be between ${MIN_YEAR} and ${MAX_YEAR}.` }
  }
  const deathYear = parseStrictInt(form.deathYear)
  if (Number.isNaN(deathYear) || (deathYear !== null && (deathYear < MIN_YEAR || deathYear > MAX_YEAR))) {
    return { error: `Death year must be between ${MIN_YEAR} and ${MAX_YEAR}.` }
  }
  if (birthYear !== null && deathYear !== null && deathYear < birthYear) {
    return { error: 'Death year cannot be before birth year.' }
  }
  return { payload: { name, birthYear, deathYear } }
}

function PersonEditForm({ person, onSaved }) {
  const [form, setForm] = useState(() => ({
    name: person.name ?? '',
    birthYear: person.birthYear != null ? String(person.birthYear) : '',
    deathYear: person.deathYear != null ? String(person.deathYear) : '',
  }))
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const [feedback, setFeedback] = useState(null)

  const savingLock = useRef(false)
  const abortRef = useRef(null)

  const nameId = useId()
  const birthId = useId()
  const deathId = useId()

  useEffect(() => () => {
    abortRef.current?.abort()
  }, [])

  async function handleSubmit(event) {
    event.preventDefault()
    if (savingLock.current) return

    const { payload, error: validationError } = validatePersonForm(form)
    if (validationError) {
      setError(validationError)
      setFeedback(null)
      return
    }

    savingLock.current = true
    setSaving(true)
    setError('')
    setFeedback(null)

    const controller = new AbortController()
    abortRef.current = controller
    const renamed = payload.name !== person.name

    try {
      const result = await editPerson(person.id, payload, { signal: controller.signal })
      if (controller.signal.aborted) return

      const updated = result?.person ?? { ...person, ...payload }
      setFeedback({
        name: updated.name,
        renamed,
        graphPending: Boolean(result?.graphPending),
      })
      onSaved(updated)
    } catch (failure) {
      if (controller.signal.aborted) return
      setError(failure?.message || 'Could not update person.')
    } finally {
      savingLock.current = false
      if (abortRef.current === controller) {
        abortRef.current = null
      }
      if (!controller.signal.aborted) {
        setSaving(false)
      }
    }
  }

  return (
    <form className="admin-person-form" onSubmit={handleSubmit} noValidate>
      <div className="admin-person-header">
        <div className="admin-credit-person">
          <span className="admin-person-avatar" aria-hidden="true">{initials(person.name)}</span>
          <div>
            <strong>{person.name}</strong>
            <span className="muted admin-mono">
              {person.id}{lifespan(person) ? ` · ${lifespan(person)}` : ''}
            </span>
          </div>
        </div>
        <Link className="button secondary admin-row-btn" to={`/people/${encodeURIComponent(person.id)}`}>
          Public page
        </Link>
      </div>

      <div className="admin-field-row admin-field-row-person">
        <label htmlFor={nameId}>
          Name *
          <input
            id={nameId}
            type="text"
            maxLength={MAX_TEXT_LENGTH}
            required
            value={form.name}
            onChange={event => setForm(prev => ({ ...prev, name: event.target.value }))}
            disabled={saving}
          />
        </label>

        <label htmlFor={birthId}>
          Birth year
          <input
            id={birthId}
            type="number"
            min={MIN_YEAR}
            max={MAX_YEAR}
            placeholder="1980"
            value={form.birthYear}
            onChange={event => setForm(prev => ({ ...prev, birthYear: event.target.value }))}
            disabled={saving}
          />
        </label>

        <label htmlFor={deathId}>
          Death year
          <input
            id={deathId}
            type="number"
            min={MIN_YEAR}
            max={MAX_YEAR}
            placeholder="—"
            value={form.deathYear}
            onChange={event => setForm(prev => ({ ...prev, deathYear: event.target.value }))}
            disabled={saving}
          />
        </label>
      </div>

      {Array.isArray(person.knownFor) && person.knownFor.length > 0 && (
        <p className="muted admin-knownfor-preview">
          Known for: {person.knownFor.map(entry => entry.title).join(' · ')}
        </p>
      )}

      {error && <p className="notice error" role="alert">{error}</p>}

      {feedback && (
        <p className={`notice ${feedback.graphPending ? 'warn' : 'success'}`} role="status">
          <strong>{feedback.name}</strong> updated.{' '}
          {feedback.graphPending
            ? 'Graph update pending; it will retry automatically.'
            : 'Catalogue and graph are both up to date.'}
          {feedback.renamed && ' Credited movie roles propagate in bounded background batches.'}
        </p>
      )}

      <div className="admin-card-actions">
        <button type="submit" disabled={saving}>
          {saving ? 'Saving…' : 'Save person'}
        </button>
      </div>
    </form>
  )
}

export default function AdminOperationsPage() {
  // 1. System health state (with abortable refresh).
  const [healthVersion, setHealthVersion] = useState(0)
  const [healthState, setHealthState] = useState({
    loading: true,
    error: '',
    data: null,
    checkedAt: '',
  })

  // 2. IMDb refresh state.
  const [confirmImdbOpen, setConfirmImdbOpen] = useState(false)
  const [refreshingImdb, setRefreshingImdb] = useState(false)
  const [imdbResult, setImdbResult] = useState(null)
  const [imdbError, setImdbError] = useState('')
  const imdbLock = useRef(false)
  const imdbAbortRef = useRef(null)

  // 3. User role state.
  const [roleUserId, setRoleUserId] = useState('')
  const [selectedRole, setSelectedRole] = useState('ANALYST')
  const [savingRole, setSavingRole] = useState(false)
  const [roleResult, setRoleResult] = useState(null)
  const [roleError, setRoleError] = useState('')
  const roleLock = useRef(false)
  const roleAbortRef = useRef(null)

  // 4. Rating moderation state.
  const [ratingId, setRatingId] = useState('')
  const [ratingInputError, setRatingInputError] = useState('')
  const [ratingModalTarget, setRatingModalTarget] = useState('')
  const [removingRating, setRemovingRating] = useState(false)
  const [ratingModalError, setRatingModalError] = useState('')
  const [ratingFeedback, setRatingFeedback] = useState(null)
  const ratingLock = useRef(false)
  const ratingAbortRef = useRef(null)

  // 5. Person lookup + edit state.
  const [personIdInput, setPersonIdInput] = useState('')
  const [personSearchQuery, setPersonSearchQuery] = useState('')
  const [personSearchState, setPersonSearchState] = useState({
    query: '',
    loading: false,
    error: '',
    results: [],
  })
  const [loadingPerson, setLoadingPerson] = useState(false)
  const [personLoadError, setPersonLoadError] = useState('')
  const [loadedPerson, setLoadedPerson] = useState(null)
  const personSearchSeq = useRef(0)
  const personLoadSeq = useRef(0)

  const userIdField = useId()
  const ratingIdField = useId()
  const personIdField = useId()

  useEffect(() => {
    const controller = new AbortController()

    Promise.resolve().then(() => {
      if (controller.signal.aborted) return null
      setHealthState(prev => ({ ...prev, loading: true, error: '' }))
      return getAdminHealth({ signal: controller.signal })
    }).then(data => {
      if (controller.signal.aborted || data === null) return
      setHealthState({
        loading: false,
        error: '',
        data,
        checkedAt: new Date().toLocaleTimeString(),
      })
    }).catch(error => {
      if (controller.signal.aborted) return
      setHealthState(prev => ({
        ...prev,
        loading: false,
        error: error?.message || 'Could not load system health.',
      }))
    })

    return () => controller.abort()
  }, [healthVersion])

  useEffect(() => () => {
    imdbAbortRef.current?.abort()
    roleAbortRef.current?.abort()
    ratingAbortRef.current?.abort()
  }, [])

  const trimmedPersonSearch = personSearchQuery.trim()

  useEffect(() => {
    if (!trimmedPersonSearch) {
      personSearchSeq.current += 1
      return undefined
    }

    let cancelled = false
    const seq = personSearchSeq.current + 1
    personSearchSeq.current = seq

    const timer = setTimeout(() => {
      if (cancelled || personSearchSeq.current !== seq) return
      setPersonSearchState(prev => ({ ...prev, query: trimmedPersonSearch, loading: true, error: '' }))

      getPeople({ q: trimmedPersonSearch, page: 0, size: PEOPLE_SEARCH_LIMIT })
        .then(people => {
          if (cancelled || personSearchSeq.current !== seq) return
          setPersonSearchState({
            query: trimmedPersonSearch,
            loading: false,
            error: '',
            results: Array.isArray(people) ? people : [],
          })
        })
        .catch(error => {
          if (cancelled || personSearchSeq.current !== seq) return
          setPersonSearchState({
            query: trimmedPersonSearch,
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
  }, [trimmedPersonSearch])

  async function handleConfirmImdbRefresh() {
    if (imdbLock.current) return
    imdbLock.current = true
    setRefreshingImdb(true)
    setImdbError('')

    const controller = new AbortController()
    imdbAbortRef.current = controller

    try {
      const result = await refreshImdb({ signal: controller.signal })
      if (controller.signal.aborted) return
      setImdbResult(result)
      setConfirmImdbOpen(false)
    } catch (error) {
      if (controller.signal.aborted) return
      setImdbError(error?.message || 'IMDb refresh failed.')
      setConfirmImdbOpen(false)
    } finally {
      imdbLock.current = false
      if (imdbAbortRef.current === controller) imdbAbortRef.current = null
      if (!controller.signal.aborted) setRefreshingImdb(false)
    }
  }

  async function handleRoleSubmit(event) {
    event.preventDefault()
    if (roleLock.current) return

    const id = roleUserId.trim()
    if (!id) {
      setRoleError('User ID is required.')
      setRoleResult(null)
      return
    }

    roleLock.current = true
    setSavingRole(true)
    setRoleError('')
    setRoleResult(null)

    const controller = new AbortController()
    roleAbortRef.current = controller

    try {
      const updated = await updateUserRole(id, selectedRole, { signal: controller.signal })
      if (controller.signal.aborted) return
      setRoleResult(updated)
    } catch (error) {
      if (controller.signal.aborted) return
      setRoleError(error?.message || 'Could not update user role.')
    } finally {
      roleLock.current = false
      if (roleAbortRef.current === controller) roleAbortRef.current = null
      if (!controller.signal.aborted) setSavingRole(false)
    }
  }

  function openRatingConfirm(event) {
    event.preventDefault()
    if (ratingLock.current) return
    const trimmed = ratingId.trim()
    if (!RATING_ID_PATTERN.test(trimmed)) {
      setRatingInputError('Enter a composite rating ID in <userId>:<movieId> format (e.g. user-1:42).')
      return
    }
    setRatingInputError('')
    setRatingModalError('')
    setRatingModalTarget(trimmed)
  }

  function closeRatingConfirm() {
    if (ratingLock.current) return
    setRatingModalTarget('')
    setRatingModalError('')
  }

  async function handleConfirmRatingRemoval() {
    if (!ratingModalTarget || ratingLock.current) return

    ratingLock.current = true
    setRemovingRating(true)
    setRatingModalError('')

    const controller = new AbortController()
    ratingAbortRef.current = controller
    const targetId = ratingModalTarget

    try {
      const result = await removeRating(targetId, { signal: controller.signal })
      if (controller.signal.aborted) return
      setRatingModalTarget('')
      setRatingId('')
      setRatingFeedback({
        id: targetId,
        graphPending: Boolean(result?.graphPending),
      })
    } catch (error) {
      if (controller.signal.aborted) return
      setRatingModalError(error?.message || 'Could not remove rating.')
    } finally {
      ratingLock.current = false
      if (ratingAbortRef.current === controller) ratingAbortRef.current = null
      if (!controller.signal.aborted) setRemovingRating(false)
    }
  }

  async function loadPersonById(rawId) {
    const id = String(rawId ?? '').trim()
    if (!id) {
      setPersonLoadError('Enter a person ID (e.g. nm0000001).')
      return
    }
    const seq = personLoadSeq.current + 1
    personLoadSeq.current = seq
    setLoadingPerson(true)
    setPersonLoadError('')

    try {
      const person = await getPerson(id)
      if (personLoadSeq.current !== seq) return
      setLoadedPerson(person)
      setPersonIdInput(person.id)
    } catch (error) {
      if (personLoadSeq.current !== seq) return
      setLoadedPerson(null)
      setPersonLoadError(error?.message || 'Could not load person.')
    } finally {
      if (personLoadSeq.current === seq) {
        setLoadingPerson(false)
      }
    }
  }

  const health = healthState.data
  const activePersonSearch = trimmedPersonSearch && personSearchState.query === trimmedPersonSearch
    ? personSearchState
    : null
  const personSearchPending = Boolean(trimmedPersonSearch)
    && (!activePersonSearch || activePersonSearch.loading)

  return (
    <AdminLayout
      title="Operations"
      crumbs={[{ label: 'Admin', to: '/admin' }, { label: 'Operations' }]}
      action={(
        <div className="admin-health-trigger">
          {healthState.checkedAt && (
            <span className="muted">Last checked {healthState.checkedAt}</span>
          )}
          <button
            type="button"
            className="secondary"
            onClick={() => setHealthVersion(version => version + 1)}
            disabled={healthState.loading}
          >
            {healthState.loading ? 'Checking…' : 'Check again'}
          </button>
        </div>
      )}
    >
      {/* 1. System health */}
      <section className="panel admin-ops-health" aria-labelledby="admin-health-heading">
        <div className="section-title">
          <div>
            <h2 id="admin-health-heading">System health</h2>
            <p className="muted">Replica set, graph database, outbox queue and maintenance cascades</p>
          </div>
        </div>

        {healthState.error && (
          <p className="notice error" role="alert">{healthState.error}</p>
        )}

        {healthState.loading && !health && (
          <p className="notice" role="status">Checking MongoDB and Neo4j status…</p>
        )}

        {health && (
          <>
            <div className="admin-store-grid">
              <div className="admin-store-card">
                <div className="admin-store-head">
                  <strong>MongoDB replica set</strong>
                  <span className={`admin-status-badge ${health.mongo ? 'online' : 'offline'}`}>
                    {health.mongo ? 'Online' : 'Offline'}
                  </span>
                </div>
                <p className="muted">
                  Primary: <span className="admin-mono">{health.primary ?? 'Unavailable'}</span>
                </p>
                {Array.isArray(health.members) && health.members.length > 0 ? (
                  <ul className="admin-members-list">
                    {health.members.map(member => (
                      <li key={member} className="admin-member-row">
                        <span className="admin-mono">{member}</span>
                        <span className={`admin-role-tag ${member === health.primary ? 'primary' : ''}`}>
                          {member === health.primary ? 'PRIMARY' : 'SECONDARY'}
                        </span>
                      </li>
                    ))}
                  </ul>
                ) : (
                  <p className="muted">No replica-set members reported.</p>
                )}
              </div>

              <div className="admin-store-card">
                <div className="admin-store-head">
                  <strong>Graph database (Neo4j)</strong>
                  <span className={`admin-status-badge ${health.neo4j ? 'online' : 'offline'}`}>
                    {health.neo4j ? 'Online' : 'Offline'}
                  </span>
                </div>
                <p className="muted">
                  {health.neo4j
                    ? 'Reachable for watchlists, recommendations and casting queries.'
                    : 'Unreachable. Catalogue writes remain durable in pending_sync and retry automatically.'}
                </p>
              </div>
            </div>

            <div className="admin-health-counters">
              <StatTile
                label="Pending graph updates"
                value={health.pendingSync != null ? fmt(health.pendingSync) : '—'}
                detail={health.pendingSync == null ? 'MongoDB unavailable' : 'Queued in pending_sync'}
              />
              <StatTile
                label="Parked sync events"
                value={health.parkedSync != null ? fmt(health.parkedSync) : '—'}
                detail={health.parkedSync == null ? 'MongoDB unavailable' : 'Needs attention after repeated failures'}
              />
              <StatTile
                label="Pending cascades"
                value={health.pendingCascades != null ? fmt(health.pendingCascades) : '—'}
                detail={health.pendingCascades == null ? 'MongoDB unavailable' : 'Batched movie/person maintenance tasks'}
              />
            </div>
          </>
        )}
      </section>

      {/* 2–4. IMDb refresh, User roles, Rating moderation */}
      <div className="admin-ops-cards">
        {/* 2. IMDb ratings refresh */}
        <section className="panel admin-ops-card" aria-labelledby="admin-imdb-heading">
          <h2 id="admin-imdb-heading">IMDb ratings refresh</h2>
          <p className="muted">
            Reload IMDb rating and vote counts from the server-configured{' '}
            <code>IMDB_RATINGS_FILE</code>.
          </p>

          {imdbResult && (
            <dl className="admin-stat-list">
              <div>
                <dt>Source rows read</dt>
                <dd>{fmt(imdbResult.sourceRows)}</dd>
              </div>
              <div>
                <dt>Movies modified</dt>
                <dd>{fmt(imdbResult.modifiedMovies)}</dd>
              </div>
            </dl>
          )}

          {imdbError && <p className="notice error" role="alert">{imdbError}</p>}

          <div className="admin-card-actions">
            <button
              type="button"
              onClick={() => {
                setImdbError('')
                setConfirmImdbOpen(true)
              }}
              disabled={refreshingImdb}
            >
              {refreshingImdb ? 'Refreshing…' : 'Run refresh'}
            </button>
          </div>
        </section>

        {/* 3. User roles */}
        <section className="panel admin-ops-card" aria-labelledby="admin-roles-heading">
          <h2 id="admin-roles-heading">User roles</h2>
          <p className="muted">
            Promote or demote an active account between User and Analyst. Admin and historical
            MovieLens accounts cannot be changed here.
          </p>

          <form className="admin-ops-form" onSubmit={handleRoleSubmit} noValidate>
            <label htmlFor={userIdField}>
              User ID
              <input
                id={userIdField}
                type="text"
                placeholder="e.g. 6a8f12c0-..."
                value={roleUserId}
                onChange={event => setRoleUserId(event.target.value)}
                disabled={savingRole}
              />
            </label>

            <fieldset className="admin-role-switch">
              <legend>Role</legend>
              <div className="segmented-control">
                {ASSIGNABLE_ROLES.map(role => (
                  <button
                    key={role}
                    type="button"
                    className={selectedRole === role ? 'active' : 'secondary'}
                    aria-pressed={selectedRole === role}
                    onClick={() => setSelectedRole(role)}
                    disabled={savingRole}
                  >
                    {role === 'USER' ? 'User' : 'Analyst'}
                  </button>
                ))}
              </div>
            </fieldset>

            {roleError && <p className="notice error" role="alert">{roleError}</p>}

            {roleResult && (
              <div className="notice success" role="status">
                <strong>{roleResult.username}</strong> (<span className="admin-mono">{roleResult.id}</span>)
                is now <strong>{roleResult.role}</strong>.
                {roleResult.registrationDate && (
                  <> Registered {new Date(roleResult.registrationDate).toLocaleDateString()}.</>
                )}
              </div>
            )}

            <div className="admin-card-actions">
              <button type="submit" disabled={savingRole}>
                {savingRole ? 'Saving…' : 'Save role'}
              </button>
            </div>
          </form>
        </section>

        {/* 4. Rating moderation */}
        <section className="panel admin-ops-card" aria-labelledby="admin-rating-heading">
          <div className="section-title">
            <h2 id="admin-rating-heading">Remove a rating</h2>
            <span className="muted">Moderation</span>
          </div>
          <p className="muted">
            Delete one rating by its composite identifier. The movie’s rating stats update in the
            same transaction.
          </p>

          <form className="admin-ops-form" onSubmit={openRatingConfirm} noValidate>
            <label htmlFor={ratingIdField}>
              Rating ID (<code>userId:movieId</code>)
              <input
                id={ratingIdField}
                type="text"
                placeholder="e.g. user-1:42"
                value={ratingId}
                onChange={event => {
                  setRatingId(event.target.value)
                  if (ratingInputError) setRatingInputError('')
                }}
                disabled={removingRating}
              />
            </label>

            {ratingInputError && <p className="notice error" role="alert">{ratingInputError}</p>}

            {ratingFeedback && (
              <p
                className={`notice ${ratingFeedback.graphPending ? 'warn' : 'success'}`}
                role="status"
              >
                Rating <span className="admin-mono">{ratingFeedback.id}</span> removed.{' '}
                {ratingFeedback.graphPending
                  ? 'Graph update pending; it will retry automatically.'
                  : 'Catalogue and graph are both up to date.'}
              </p>
            )}

            <div className="admin-card-actions">
              <button type="submit" className="danger" disabled={removingRating}>
                Remove rating
              </button>
            </div>
          </form>
        </section>
      </div>

      {/* 5. Person editing */}
      <section className="panel admin-ops-person" aria-labelledby="admin-person-heading">
        <div className="section-title">
          <div>
            <h2 id="admin-person-heading">Edit a person</h2>
            <p className="muted">
              Update an actor or director’s name, birth year, or death year. Renaming a credited
              person updates movie credits in bounded background batches.
            </p>
          </div>
        </div>

        <div className="admin-person-lookup-grid">
          <form
            className="admin-person-id-form"
            onSubmit={event => {
              event.preventDefault()
              loadPersonById(personIdInput)
            }}
          >
            <label htmlFor={personIdField}>
              Load by Person ID
              <div className="admin-inline-field">
                <input
                  id={personIdField}
                  type="text"
                  placeholder="e.g. nm0000158"
                  value={personIdInput}
                  onChange={event => setPersonIdInput(event.target.value)}
                  disabled={loadingPerson}
                />
                <button type="submit" className="secondary" disabled={loadingPerson}>
                  {loadingPerson ? 'Loading…' : 'Load'}
                </button>
              </div>
            </label>
          </form>

          <div className="admin-person-search-box">
            <SearchInput
              value={personSearchQuery}
              onChange={setPersonSearchQuery}
              onClear={() => setPersonSearchQuery('')}
              label="Search people by name to edit"
              placeholder="Or search person by name…"
            />

            {trimmedPersonSearch && (
              <div className="admin-picker-results" role="region" aria-label="People search matches">
                {personSearchPending && <p className="muted">Searching people…</p>}
                {!personSearchPending && activePersonSearch?.error && (
                  <p className="notice error" role="alert">{activePersonSearch.error}</p>
                )}
                {!personSearchPending
                  && activePersonSearch
                  && !activePersonSearch.error
                  && activePersonSearch.results.length === 0 && (
                    <p className="muted">No people matched “{trimmedPersonSearch}”.</p>
                  )}
                {!personSearchPending
                  && activePersonSearch
                  && !activePersonSearch.error
                  && activePersonSearch.results.length > 0 && (
                    <ul className="admin-picker-list">
                      {activePersonSearch.results.map(person => (
                        <li key={person.id} className="admin-picker-item">
                          <div className="admin-credit-person">
                            <span className="admin-person-avatar" aria-hidden="true">
                              {initials(person.name)}
                            </span>
                            <div>
                              <strong>{person.name}</strong>
                              <span className="muted">
                                {person.id}{lifespan(person) ? ` · ${lifespan(person)}` : ''}
                              </span>
                            </div>
                          </div>
                          <button
                            type="button"
                            className="secondary admin-row-btn"
                            disabled={loadingPerson}
                            onClick={() => {
                              setPersonSearchQuery('')
                              loadPersonById(person.id)
                            }}
                          >
                            Edit
                          </button>
                        </li>
                      ))}
                    </ul>
                  )}
              </div>
            )}
          </div>
        </div>

        {personLoadError && <p className="notice error" role="alert">{personLoadError}</p>}

        {loadedPerson && (
          <PersonEditForm
            key={loadedPerson.id}
            person={loadedPerson}
            onSaved={updated => setLoadedPerson(updated)}
          />
        )}
      </section>

      {/* IMDb refresh confirmation modal */}
      <Modal
        open={confirmImdbOpen}
        title="Run IMDb ratings refresh?"
        onClose={() => { if (!imdbLock.current) setConfirmImdbOpen(false) }}
        actions={(
          <>
            <button
              type="button"
              className="secondary"
              onClick={() => setConfirmImdbOpen(false)}
              disabled={refreshingImdb}
            >
              Cancel
            </button>
            <button
              type="button"
              onClick={handleConfirmImdbRefresh}
              disabled={refreshingImdb}
            >
              {refreshingImdb ? 'Refreshing…' : 'Confirm refresh'}
            </button>
          </>
        )}
      >
        <p>
          This validates and streams the server-configured <code>IMDB_RATINGS_FILE</code>, replacing
          IMDb rating and vote counts on matching movies in 1,000-row batches.
        </p>
      </Modal>

      {/* Rating moderation confirmation modal */}
      <Modal
        open={Boolean(ratingModalTarget)}
        title="Remove rating?"
        onClose={closeRatingConfirm}
        actions={(
          <>
            <button
              type="button"
              className="secondary"
              onClick={closeRatingConfirm}
              disabled={removingRating}
            >
              Cancel
            </button>
            <button
              type="button"
              className="danger"
              onClick={handleConfirmRatingRemoval}
              disabled={removingRating}
            >
              {removingRating ? 'Removing…' : 'Remove rating'}
            </button>
          </>
        )}
      >
        <p>
          Permanently remove rating <strong className="admin-mono">{ratingModalTarget}</strong>?
          The movie’s audience stats update atomically in MongoDB and Neo4j syncs automatically.
        </p>
        {ratingModalError && <p className="notice error" role="alert">{ratingModalError}</p>}
      </Modal>
    </AdminLayout>
  )
}
