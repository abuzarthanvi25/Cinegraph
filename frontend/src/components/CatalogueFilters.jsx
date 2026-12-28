import { useState } from 'react'
import Chip from './Chip'
import SearchInput from './SearchInput'
import { GENRES } from '../constants'

const MIN_RATINGS = [['', 'Any'], ['10', '10+'], ['50', '50+'], ['500', '500+']]

// Sidebar form. Changes stay local until "Apply filters" is pressed.
export default function CatalogueFilters({ initial, onApply, onReset }) {
  const [draft, setDraft] = useState(initial)
  const set = (key, value) => setDraft(current => ({ ...current, [key]: value }))

  function submit(event) {
    event.preventDefault()
    onApply({ ...draft, q: draft.q.trim() })
  }

  return (
    <form className="panel filter-panel" onSubmit={submit}>
      <div className="filter-head">
        <h2>Filters</h2>
        <button type="button" className="quiet" onClick={onReset}>Reset</button>
      </div>

      <label>
        Title
        <SearchInput value={draft.q} placeholder="Search titles" label="Search titles"
          onChange={value => set('q', value)} onClear={() => set('q', '')} />
      </label>

      <fieldset>
        <legend>Genre</legend>
        <div className="chip-group">
          <Chip selected={!draft.genre} onClick={() => set('genre', '')}>All</Chip>
          {GENRES.map(genre => (
            <Chip key={genre} selected={draft.genre === genre} onClick={() => set('genre', genre)}>
              {genre}
            </Chip>
          ))}
        </div>
      </fieldset>

      <fieldset>
        <legend>Release year</legend>
        <div className="year-range">
          <input type="number" min="1800" max="2100" placeholder="From" aria-label="Released from"
            value={draft.yearFrom} onChange={event => set('yearFrom', event.target.value)} />
          <span>–</span>
          <input type="number" min="1800" max="2100" placeholder="To" aria-label="Released until"
            value={draft.yearTo} onChange={event => set('yearTo', event.target.value)} />
        </div>
      </fieldset>

      <fieldset>
        <legend>Minimum number of ratings</legend>
        <div className="segmented">
          {MIN_RATINGS.map(([value, label]) => (
            <button key={label} type="button" aria-pressed={draft.minRatings === value}
              className={draft.minRatings === value ? 'selected' : ''} onClick={() => set('minRatings', value)}>
              {label}
            </button>
          ))}
        </div>
      </fieldset>

      <button type="submit">Apply filters</button>
    </form>
  )
}
