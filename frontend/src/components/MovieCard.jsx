import { Link } from 'react-router-dom'
import Poster from './Poster'
import { fmt } from './format'

export default function MovieCard({ m }) {
  const year = m.releaseYear ?? m.year
  return (
    <Link className="movie-card" to={`/movies/${encodeURIComponent(m.id)}`}>
      <Poster title={m.title} year={year} genres={m.genres} />
      <div className="card-title">{m.title}</div>
      <div className="muted">{[year, m.runtimeMinutes && `${m.runtimeMinutes} min`].filter(Boolean).join(' · ')}</div>
      {m.ratingStats && (
        <div className="rating">★ {fmt(m.ratingStats.avg)} <span className="muted">({fmt(m.ratingStats.count)})</span></div>
      )}
      {!m.ratingStats && m.score != null && <div className="muted">{fmt(m.score)} shared viewers</div>}
      {m.imdbRating != null && <span className="chip">IMDb {fmt(m.imdbRating)}</span>}
    </Link>
  )
}
