import { Link, useParams, useSearchParams } from 'react-router-dom'
import { getPeople } from '../api/catalogue'
import { PAGE_SIZE } from '../constants'
import { Pager, Status, useLoad } from '../components/Shared'
import PersonDetail from '../components/PersonDetail'
import { initials, lifespan, toPage } from '../components/format'

// List on the left, selected person on the right (/people/:id). The search stays in the URL.
export default function PeoplePage() {
  const { id } = useParams()
  const [params, setParams] = useSearchParams()
  const q = params.get('q') ?? ''
  const page = toPage(params.get('page'))
  const list = useLoad(() => getPeople({ q, page, size: PAGE_SIZE }), [q, page])
  const search = params.toString() ? `?${params}` : ''

  function submit(event) {
    event.preventDefault()
    const value = new FormData(event.currentTarget).get('q').trim()
    setParams(value ? { q: value } : {})
  }

  function goTo(nextPage) {
    const next = new URLSearchParams(params)
    if (nextPage) next.set('page', nextPage)
    else next.delete('page')
    setParams(next)
  }

  return (
    <div className="people-layout">
      <aside className="panel people-list">
        <div className="filter-head">
          <h2>People</h2>
          <span className="muted">Actors and directors</span>
        </div>
        <form onSubmit={submit} role="search">
          <input key={q} name="q" type="search" defaultValue={q} placeholder="Search people"
            aria-label="Search people" />
        </form>

        <Status state={list} empty="No people found.">
          {people => (
            <>
              <ul>
                {people.map(person => (
                  <li key={person.id}>
                    <Link className={`person-row${person.id === id ? ' active' : ''}`}
                      to={`/people/${encodeURIComponent(person.id)}${search}`}>
                      <span className="avatar" aria-hidden="true">{initials(person.name)}</span>
                      <span>
                        <strong>{person.name}</strong>
                        <small className="muted">{lifespan(person)}</small>
                      </span>
                    </Link>
                  </li>
                ))}
              </ul>
              <Pager page={page} setPage={goTo} length={people.length} />
            </>
          )}
        </Status>
      </aside>

      {id ? (
        <PersonDetail key={id} id={id} />
      ) : (
        <section className="panel person-detail empty-detail">
          <p className="muted">Select a person to see their details and films.</p>
        </section>
      )}
    </div>
  )
}
