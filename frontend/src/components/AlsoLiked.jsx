import { Link } from 'react-router-dom'
import { getAlsoLiked } from '../api/catalogue'
import { fmt } from './format'
import Poster from './Poster'
import Status from './Status'
import { useLoad } from './useLoad'

// Graph query 1, read from Neo4j.
export default function AlsoLiked({ movieId }) {
  const similar = useLoad(() => getAlsoLiked(movieId), [movieId])
  const top = similar.data?.[0]?.score || 1

  return (
    <section className="panel also-liked">
      <h2>Viewers also liked</h2>
      <Status state={similar} empty="Not enough shared high ratings yet.">
        {rows => (
          <ol>
            {rows.map(movie => (
              <li key={movie.id}>
                <Link to={`/movies/${movie.id}`}>
                  <Poster title={movie.title} />
                  <span>
                    <strong>{movie.title}</strong>
                    <span className="share">
                      <span className="share-bar"><span style={{ width: `${(movie.score / top) * 100}%` }} /></span>
                      <small>{fmt(movie.score)} shared viewers</small>
                    </span>
                  </span>
                </Link>
              </li>
            ))}
          </ol>
        )}
      </Status>
      <p className="muted panel-note">Ranked by viewers who gave both movies 4 stars or more</p>
    </section>
  )
}
