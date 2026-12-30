import { useState } from 'react'
import { recommendations, watch } from '../api/accounts'
import { getMovies } from '../api/catalogue'
import RecentRatings from '../components/RecentRatings'
import RecommendationCard from '../components/RecommendationCard'
import Status from '../components/Status'
import WatchlistPanel from '../components/WatchlistPanel'
import { fmt } from '../components/format'
import { useLoad } from '../components/useLoad'
import { useAuth } from '../context/AuthContext'

const COUNT = 8

export default function ForYouPage() {
  const { account } = useAuth()
  // Bumped after any watchlist change: saved movies leave the recommendations and join the watchlist.
  const [version, setVersion] = useState(0)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const recs = useLoad(() => recommendations(COUNT), [version])
  // Cold start (nothing rated 4+ or saved yet): show the most rated movies instead.
  const coldStart = recs.data?.length === 0
  const popular = useLoad(
    () => (coldStart ? getMovies({ sort: 'popular', size: COUNT }) : Promise.resolve([])),
    [coldStart],
  )
  const changed = () => setVersion(value => value + 1)

  async function save(id) {
    setBusy(true)
    setError('')
    try {
      await watch(id)
      changed()
    } catch (failure) {
      setError(failure.status === 404
        ? 'Your account is still being added to the graph. Try again in a few seconds.'
        : failure.message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <>
      <div className="page-head">
        <div>
          <h1>Welcome back, {account.username}</h1>
          <p>Here is what to watch next, picked from viewers who liked the same movies as you.</p>
        </div>
      </div>

      <section className="panel">
        <div className="panel-heading">
          <h2>{coldStart ? 'Popular to start with' : 'Recommended for you'}</h2>
          <span className="muted">
            {coldStart
              ? 'Rate movies 4 stars or more, or save them, to get personal recommendations.'
              : 'Based on your watchlist and the movies you rated 4 stars or more. '
                + 'Movies you already rated or saved are left out.'}
          </span>
        </div>
        {error && <p className="notice error" role="alert">{error}</p>}
        <Status state={coldStart ? popular : recs}>
          {rows => (
            <div className="rec-grid">
              {rows.map(movie => (
                <RecommendationCard key={movie.id} movie={movie} busy={busy} onSave={save}
                  detail={coldStart
                    ? `${fmt(movie.ratingStats.count)} ratings`
                    : `${fmt(movie.score)} similar viewers`} />
              ))}
            </div>
          )}
        </Status>
      </section>

      <div className="home-columns">
        <WatchlistPanel version={version} onChange={changed} />
        <RecentRatings />
      </div>
    </>
  )
}
