import { Link } from 'react-router-dom'

export default function GuestRatingCard() {
  return (
    <aside className="rating-card">
      <small className="eyebrow">Your rating</small>
      <p>Log in to rate this movie and save it to your watchlist.</p>
      <Link className="button" to="/login">Log in</Link>
    </aside>
  )
}
