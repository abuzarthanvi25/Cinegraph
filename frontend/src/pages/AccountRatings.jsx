import { useState } from 'react'
import { ratings, rate, removeRating } from '../api/accounts'
import { useLoad } from '../components/useLoad'
import Pager from '../components/Pager'
import StarRating from '../components/StarRating'

const SIZE = 20

export default function AccountRatings() {
  const [page, setPage] = useState(0)
  const [editing, setEditing] = useState(null)
  const [score, setScore] = useState(0)
  const [busy, setBusy] = useState(false)
  const [note, setNote] = useState('')
  const [error, setError] = useState('')
  const { data, loading, error: loadError, reload } = useLoad(() => ratings({ page, size: SIZE }), [page])

  async function change(movieId, remove = false) {
    setBusy(true)
    setError('')
    setNote('')
    try {
      const result = remove ? await removeRating(movieId) : await rate(movieId, score)
      const done = remove ? 'Rating removed.' : 'Rating saved.'
      setNote(result.graphPending ? `${done} Graph update pending.` : done)
      setEditing(null)
      if (remove && data.length === 1 && page > 0) setPage(page - 1)
      else reload()
    } catch (failure) {
      setError(failure.message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <section className="panel">
      <h2>Your ratings</h2>
      {note && <p className="notice" role="status">{note}</p>}
      {error && <p className="notice error" role="alert">{error}</p>}
      {loading && <p role="status">Loading ratings…</p>}
      {loadError && <p role="alert">{loadError} <button onClick={reload}>Retry</button></p>}
      {data?.length === 0 && <p>No ratings on this page.</p>}
      {data?.map(item => (
        <div className="account-rating" key={item.id}>
          <div><strong>{item.title}</strong><p>{item.rating}/5 · {new Date(item.ratedAt).toLocaleDateString()}</p></div>
          {editing === item.movieId ? (
            <div>
              <StarRating value={score} onChange={setScore} disabled={busy} />
              <button disabled={busy} onClick={() => change(item.movieId)}>Save</button>
              <button className="secondary" disabled={busy} onClick={() => setEditing(null)}>Cancel</button>
            </div>
          ) : <div className="account-actions">
            <button className="secondary" disabled={busy}
              onClick={() => { setEditing(item.movieId); setScore(item.rating) }}>Edit</button>
            <button className="secondary" disabled={busy} onClick={() => change(item.movieId, true)}>Remove</button>
          </div>}
        </div>
      ))}
      {data && <Pager page={page} setPage={value => { setEditing(null); setPage(value) }}
        length={data.length} size={SIZE} />}
    </section>
  )
}
