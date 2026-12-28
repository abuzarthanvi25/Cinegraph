// Text box with a search icon and a clear (×) button, as in the mock-ups.
export default function SearchInput({ value, onChange, onClear, label, placeholder }) {
  return (
    <div className="search-input">
      <svg aria-hidden="true" viewBox="0 0 24 24" width="18" height="18">
        <circle cx="11" cy="11" r="7" fill="none" stroke="currentColor" strokeWidth="2" />
        <path d="m20 20-3.5-3.5" stroke="currentColor" strokeWidth="2" strokeLinecap="round" />
      </svg>
      <input type="text" value={value} placeholder={placeholder} aria-label={label}
        onChange={event => onChange(event.target.value)} />
      {value && (
        <button type="button" className="clear" aria-label="Clear search" onClick={onClear}>×</button>
      )}
    </div>
  )
}
