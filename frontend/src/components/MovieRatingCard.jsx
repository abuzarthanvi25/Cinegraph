import { useState } from 'react'
import { ownRating, rate, removeRating, unwatch, watch, watchStatus } from '../api/accounts'
import StarRating from './StarRating'
import { useLoad } from './useLoad'

const GRAPH_PENDING = 'Saved. The graph update is pending and will retry automatically.'

// The rating is written to MongoDB (then synced to Neo4j); the watchlist lives only in Neo4j.
export default function MovieRatingCard({ movieId, onRated }) {
  const mine = useLoad(() => ownRating(movieId), [movieId])
  const saved = useLoad(() => watchStatus(movieId), [movieId])
  const [busy, setBusy] = useState(false)
  const [note, setNote] = useState('')
  const [error, setError] = useState('')

  async function run(action, done) {
    setBusy(true)
    setNote('')
    setError('')
    try {
      const result = await action()
      setNote(result?.graphPending ? GRAPH_PENDING : '')
      done()
    } catch (failure) {
      setError(failure.status === 404 && failure.message.includes('graph')
        ? 'Your account is still being added to the graph. Try again in a few seconds.'
        : failure.message)
    } finally {
      setBusy(false)
    }
  }

  const rating = mine.data
  const watchlisted = saved.data?.watchlisted

  return (
    <aside className="rating-card">
      <StarRating label="Your rating" value={rating?.rating ?? 0} disabled={busy || mine.loading}
        onChange={score => run(() => rate(movieId, score), () => { mine.reload(); onRated() })} />
      {rating && (
        <p className="rated-on">
          Rated on {new Date(rating.ratedAt).toLocaleDateString(undefined, { dateStyle: 'medium' })} ·{' '}
          <button type="button" className="link-button" disabled={busy}
            onClick={() => run(() => removeRating(movieId), () => { mine.reload(); onRated() })}>
            Remove rating
          </button>
        </p>
      )}
      {!rating && !mine.loading && <p className="rated-on">Click a star to rate (half stars allowed).</p>}

      <button type="button" className={`watch-button${watchlisted ? ' active' : ''}`}
        disabled={busy || saved.loading || Boolean(saved.error)}
        onClick={() => run(() => (watchlisted ? unwatch(movieId) : watch(movieId)), saved.reload)}>
        <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
          <path d="M6 3h12v18l-6-4-6 4z" fill={watchlisted ? 'currentColor' : 'none'}
            stroke="currentColor" strokeWidth="2" strokeLinejoin="round" />
        </svg>
        {watchlisted ? 'In your watchlist' : 'Add to watchlist'}
      </button>
      <p className="muted watch-hint">{watchlisted ? 'Click again to remove it' : 'Saved movies feed your recommendations'}</p>

      {note && <p className="notice" role="status">{note}</p>}
      {(error || mine.error || saved.error) && (
        <p className="notice error" role="alert">{error || mine.error || saved.error}</p>
      )}
    </aside>
  )
}
