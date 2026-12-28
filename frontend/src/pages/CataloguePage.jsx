import { Link, useSearchParams } from 'react-router-dom'
import { getMovies } from '../api/catalogue'
import { useAuth } from '../context/AuthContext'
import { PAGE_SIZE } from '../constants'
import { Chip, MovieGrid, Pager, Status, useLoad } from '../components/Shared'
import CatalogueFilters from '../components/CatalogueFilters'
import { toPage } from '../components/format'

const SORTS = [['popular', 'Most rated'], ['rating', 'Highest rated'], ['year', 'Newest'], ['title', 'Title A–Z']]
const FILTER_KEYS = ['q', 'genre', 'yearFrom', 'yearTo', 'minRatings']

// Filters, sort and page live in the URL, so the header search (/?q=...) and the back button work.
export default function CataloguePage() {
  const [params, setParams] = useSearchParams()
  const { account, checking } = useAuth()
  const filters = Object.fromEntries(FILTER_KEYS.map(key => [key, params.get(key) ?? '']))
  const sort = params.get('sort') ?? 'popular'
  const page = toPage(params.get('page'))
  const result = useLoad(
    () => getMovies({ ...filters, sort, page, size: PAGE_SIZE }),
    [params.toString()])

  // Any change other than paging goes back to the first page.
  function update(changes) {
    const next = new URLSearchParams(params)
    for (const [key, value] of Object.entries(changes)) {
      if (value === '' || value == null) next.delete(key)
      else next.set(key, value)
    }
    if (!('page' in changes)) next.delete('page')
    setParams(next)
  }

  const active = [
    filters.q && { label: `“${filters.q}”`, clear: { q: '' } },
    filters.genre && { label: filters.genre, clear: { genre: '' } },
    (filters.yearFrom || filters.yearTo) && {
      label: `${filters.yearFrom || '…'}–${filters.yearTo || '…'}`,
      clear: { yearFrom: '', yearTo: '' },
    },
    filters.minRatings && { label: `${filters.minRatings}+ ratings`, clear: { minRatings: '' } },
  ].filter(Boolean)

  return (
    <div className="catalogue-layout">
      <CatalogueFilters key={params.toString()} initial={filters} onApply={update}
        onReset={() => setParams(sort === 'popular' ? {} : { sort })} />

      <section>
        <div className="page-head">
          <div>
            <h1>Catalogue</h1>
            {result.data && <p>{rangeText(page, result.data.length)}</p>}
          </div>
          <label className="sort-select">
            Sort by
            <select value={sort} onChange={event => update({ sort: event.target.value })}>
              {SORTS.map(([value, label]) => <option key={value} value={value}>{label}</option>)}
            </select>
          </label>
        </div>

        {!checking && !account && (
          <div className="guest-banner">
            <span>You are browsing as a guest. Log in to rate movies, keep a watchlist and get recommendations.</span>
            <Link className="button secondary" to="/login">Log in</Link>
            <Link className="button" to="/register">Create account</Link>
          </div>
        )}

        {active.length > 0 && (
          <div className="active-filters">
            <span className="muted">Active:</span>
            {active.map(item => <Chip key={item.label} onRemove={() => update(item.clear)}>{item.label}</Chip>)}
          </div>
        )}

        <Status state={result} empty="No movies match these filters.">
          {movies => (
            <>
              <MovieGrid movies={movies} />
              <Pager page={page} setPage={value => update({ page: value || '' })} length={movies.length} />
            </>
          )}
        </Status>
      </section>
    </div>
  )
}

// The API returns one page without a total, so show the position instead of "x of y".
function rangeText(page, count) {
  if (count === 0) return 'No movies on this page'
  const first = page * PAGE_SIZE + 1
  return `Showing ${first}–${first + count - 1}`
}
