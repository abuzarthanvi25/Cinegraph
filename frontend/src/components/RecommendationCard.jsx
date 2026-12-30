import { Link } from 'react-router-dom'
import Poster from './Poster'

export default function RecommendationCard({ movie, detail, onSave, busy }) {
  return (
    <div className="rec-card">
      <div className="rec-poster">
        <Link to={`/movies/${movie.id}`} tabIndex={-1} aria-hidden="true"><Poster title={movie.title} /></Link>
        <button type="button" className="rec-save" disabled={busy} onClick={() => onSave(movie.id)}
          aria-label={`Add ${movie.title} to watchlist`} title="Add to watchlist">
          <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
            <path d="M6 3h12v18l-6-4-6 4z" fill="none" stroke="currentColor" strokeWidth="2" strokeLinejoin="round" />
          </svg>
        </button>
      </div>
      <Link className="card-title" to={`/movies/${movie.id}`}>{movie.title}</Link>
      <div className="muted">{detail}</div>
    </div>
  )
}
