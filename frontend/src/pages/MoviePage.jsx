import { useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { getMovie } from '../api/catalogue'
import AlsoLiked from '../components/AlsoLiked'
import CastList from '../components/CastList'
import GuestRatingCard from '../components/GuestRatingCard'
import MovieRatingCard from '../components/MovieRatingCard'
import Poster from '../components/Poster'
import Stars from '../components/Stars'
import Status from '../components/Status'
import { fmt, splitTitle } from '../components/format'
import { useLoad } from '../components/useLoad'
import { useAuth } from '../context/AuthContext'

export default function MoviePage() {
  const { id } = useParams()
  const { account, checking } = useAuth()
  const details = useLoad(() => getMovie(id), [id])
  // After rating, fetch the movie again quietly so the average updates without reloading the page.
  const [refreshed, setRefreshed] = useState(null)
  const refreshStats = () => getMovie(id).then(setRefreshed).catch(() => {})

  return (
    <Status state={details}>
      {movie => {
        const { name, year: titleYear } = splitTitle(movie.title)
        const year = movie.releaseYear ?? titleYear
        const stats = refreshed?.id === movie.id ? refreshed.ratingStats : movie.ratingStats
        const genre = movie.genres[0]

        return (
          <>
            <section className="movie-hero">
              <Poster title={movie.title} large />
              <div className="movie-hero-text">
                <nav className="breadcrumb" aria-label="Breadcrumb">
                  <Link to="/">Catalogue</Link>
                  {genre && <> › <Link to={`/?genre=${encodeURIComponent(genre)}`}>{genre}</Link></>}
                  {' › '}<span>{name}</span>
                </nav>
                <h1>{name} {year && <span className="title-year">({year})</span>}</h1>
                <div className="movie-meta">
                  {[year, movie.runtimeMinutes && `${movie.runtimeMinutes} min`].filter(Boolean).join(' · ')}
                  {movie.genres.map(g => <span className="genre-tag" key={g}>{g}</span>)}
                  {movie.imdbId && <span>IMDb {movie.imdbId}</span>}
                </div>

                <div className="movie-scores">
                  <div>
                    <small className="eyebrow">CineGraph rating</small>
                    <p><strong>{stats.avg == null ? '—' : stats.avg.toFixed(2)}</strong> / 5 <Stars value={stats.avg} /></p>
                    <span>{stats.count ? `from ${fmt(stats.count)} viewer ratings` : 'No viewer ratings yet'}</span>
                  </div>
                  <div>
                    <small className="eyebrow">IMDb rating</small>
                    <p><strong>{movie.imdbRating == null ? '—' : movie.imdbRating.toFixed(1)}</strong> / 10</p>
                    <span>{movie.imdbVotes ? `${fmt(movie.imdbVotes)} votes` : 'No IMDb votes'}</span>
                  </div>
                </div>
              </div>
              {!checking && (account
                ? <MovieRatingCard movieId={movie.id} onRated={refreshStats} />
                : <GuestRatingCard />)}
            </section>

            <div className="movie-columns">
              <CastList roles={movie.movieRoles} />
              <AlsoLiked movieId={movie.id} />
            </div>
          </>
        )
      }}
    </Status>
  )
}
