import { useState } from 'react'
import { Link } from 'react-router-dom'
import { getMovies, getPerson } from '../api/catalogue'
import { initials, lifespan } from './format'
import MovieGrid from './MovieGrid'
import Pager from './Pager'
import Poster from './Poster'
import StatTile from './StatTile'
import Status from './Status'
import { useLoad } from './useLoad'

const FILM_PAGE_SIZE = 10

export default function PersonDetail({ id }) {
  const [page, setPage] = useState(0)
  const person = useLoad(() => getPerson(id), [id])
  const films = useLoad(() => getMovies({ personId: id, page, size: FILM_PAGE_SIZE }), [id, page])

  return (
    <section className="panel person-detail">
      <Status state={person}>
        {p => (
          <>
            <div className="person-hero">
              <div className="avatar large" aria-hidden="true">{initials(p.name)}</div>
              <div>
                <small className="eyebrow">Person</small>
                <h1>{p.name}</h1>
                <p className="muted">{[lifespan(p), `IMDb ${p.id}`].filter(Boolean).join(' · ')}</p>
              </div>
            </div>

            <div className="stat-grid">
              <StatTile label="Birth year" value={p.birthYear} />
              <StatTile label="Death year" value={p.deathYear} />
              <StatTile label="Known for" value={p.knownFor.length} detail="titles" />
            </div>

            <h2 className="with-subtitle">Known for</h2>
            <p className="muted subtitle">Their most-voted catalogue movies on IMDb (up to 5)</p>
            {p.knownFor.length === 0 && <p className="muted">No known-for titles.</p>}
            <div className="known-for">
              {p.knownFor.map(k => (
                <Link key={k.movieId} to={`/movies/${k.movieId}`}>
                  <Poster title={k.title} />
                  <span>{k.title}</span>
                </Link>
              ))}
            </div>
          </>
        )}
      </Status>

      <h2>In the catalogue</h2>
      <Status state={films} empty="No catalogue movies for this person.">
        {rows => (
          <>
            <MovieGrid movies={rows} />
            <Pager page={page} setPage={setPage} length={rows.length} size={FILM_PAGE_SIZE} />
          </>
        )}
      </Status>
    </section>
  )
}
