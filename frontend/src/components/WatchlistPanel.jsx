import { useState } from 'react'
import { Link } from 'react-router-dom'
import { unwatch, watchlist } from '../api/accounts'
import Pager from './Pager'
import Poster from './Poster'
import Status from './Status'
import { useLoad } from './useLoad'

const SIZE = 5

// Read from Neo4j (the watchlist owner). version changes when the page saves a movie.
export default function WatchlistPanel({ version, onChange }) {
  const [page, setPage] = useState(0)
  const [error, setError] = useState('')
  const saved = useLoad(() => watchlist({ page, size: SIZE }), [page, version])

  async function remove(id) {
    setError('')
    try {
      await unwatch(id)
      if (saved.data.length === 1 && page > 0) setPage(page - 1)
      onChange()
    } catch (failure) {
      setError(failure.message)
    }
  }

  return (
    <section className="panel home-list">
      <h2>Your watchlist</h2>
      {error && <p className="notice error" role="alert">{error}</p>}
      <Status state={saved} empty="Your watchlist is empty. Save movies from their page or from the recommendations.">
        {rows => (
          <>
            <ul>
              {rows.map(movie => (
                <li key={movie.id}>
                  <Link className="home-movie" to={`/movies/${movie.id}`}>
                    <Poster title={movie.title} />
                    <strong>{movie.title}</strong>
                  </Link>
                  <Link className="button secondary" to={`/movies/${movie.id}`}>☆ Rate</Link>
                  <button type="button" className="secondary icon-button" onClick={() => remove(movie.id)}
                    aria-label={`Remove ${movie.title} from watchlist`} title="Remove">✕</button>
                </li>
              ))}
            </ul>
            {(page > 0 || rows.length === SIZE) && (
              <Pager page={page} setPage={setPage} length={rows.length} size={SIZE} />
            )}
          </>
        )}
      </Status>
    </section>
  )
}
