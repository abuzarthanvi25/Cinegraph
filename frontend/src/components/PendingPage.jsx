import { Link } from 'react-router-dom'

// Feature pages arrive in later migration steps. Avoid importing non-existent modules.
export default function PendingPage({ title, unavailable = false }) {
  return (
    <section className="panel">
      <h1>{title}</h1>
      <p className="muted">{unavailable ? 'This route does not exist.' : 'This feature is not available yet.'}</p>
      <Link to="/">Return to catalogue</Link>
    </section>
  )
}
