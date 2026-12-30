import { Link } from 'react-router-dom'
import { ratings } from '../api/accounts'
import Stars from './Stars'
import Status from './Status'
import { useLoad } from './useLoad'

// The five newest ratings, from MongoDB. The full, editable list is on the account page.
export default function RecentRatings() {
  const recent = useLoad(() => ratings({ page: 0, size: 5 }), [])

  return (
    <section className="panel home-list">
      <div className="panel-heading">
        <h2>Your recent ratings</h2>
        <span className="muted">Newest first</span>
        <Link to="/account">See all ratings</Link>
      </div>
      <Status state={recent} empty="No ratings yet. Rate a movie from its page.">
        {rows => (
          <ul>
            {rows.map(item => (
              <li key={item.id}>
                <Link className="recent-title" to={`/movies/${item.movieId}`}>
                  <strong>{item.title}</strong>
                  <small>{item.genres.join(' · ')}</small>
                </Link>
                <Stars value={item.rating} />
                <strong className="recent-score">{item.rating.toFixed(1)}</strong>
                <span className="muted">
                  {new Date(item.ratedAt).toLocaleDateString(undefined, { dateStyle: 'medium' })}
                </span>
              </li>
            ))}
          </ul>
        )}
      </Status>
    </section>
  )
}
