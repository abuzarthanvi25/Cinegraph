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
      <div className="card-meta">
        {m.ratingStats && (
          <span className="rating">★ {fmt(m.ratingStats.avg)} <span className="muted">({fmt(m.ratingStats.count)})</span></span>
        )}
        {!m.ratingStats && m.score != null && <span className="muted">{fmt(m.score)} shared viewers</span>}
        {m.imdbRating != null && <span className="imdb-tag">IMDb {fmt(m.imdbRating)}</span>}
      </div>
    </Link>
  )
}
