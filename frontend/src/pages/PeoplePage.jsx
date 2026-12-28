import { useState } from 'react'
import { Link, useParams, useSearchParams } from 'react-router-dom'
import { getPeople } from '../api/catalogue'
import { PAGE_SIZE } from '../constants'
import { Pager, Status, useLoad } from '../components/Shared'
import PersonDetail from '../components/PersonDetail'
import SearchInput from '../components/SearchInput'
import { initials, lifespan, toPage } from '../components/format'

// List on the left, selected person on the right (/people/:id). The search stays in the URL.
export default function PeoplePage() {
  const { id } = useParams()
  const [params, setParams] = useSearchParams()
  const q = params.get('q') ?? ''
  const page = toPage(params.get('page'))
  const list = useLoad(() => getPeople({ q, page, size: PAGE_SIZE }), [q, page])
  const search = params.toString() ? `?${params}` : ''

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
        <PeopleSearch key={q} initial={q} onSearch={value => setParams(value ? { q: value } : {})} />

        <Status state={list} empty="No people found.">
          {people => (
            <>
              <ul>
                {people.map(person => (
                  <li key={person.id}>
                    <Link className={`person-row${person.id === id ? ' active' : ''}`}
                      to={`/people/${encodeURIComponent(person.id)}${search}`}>
                      <span className="avatar" aria-hidden="true">{initials(person.name)}</span>
                      <span className="person-text">
                        <strong>{person.name}</strong>
                        <small className="muted">{lifespan(person)}</small>
                      </span>
                      <span className="chevron" aria-hidden="true">›</span>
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

// Keyed by the URL query, so going back in history refills the box.
function PeopleSearch({ initial, onSearch }) {
  const [value, setValue] = useState(initial)

  function submit(event) {
    event.preventDefault()
    onSearch(value.trim())
  }

  return (
    <form onSubmit={submit} role="search">
      <SearchInput value={value} onChange={setValue} placeholder="Search people" label="Search people"
        onClear={() => { setValue(''); onSearch('') }} />
    </form>
  )
}
