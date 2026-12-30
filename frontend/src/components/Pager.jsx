// The API pages without a total count, so "Next" is disabled once a page comes back short.
export default function Pager({ page, setPage, length, size = 20 }) {
  const from = page * size + 1
  return (
    <nav className="pager" aria-label="Pagination">
      <span className="muted">{length > 0 ? `${from}–${from + length - 1}` : 'No more results'}</span>
      <div className="pager-buttons">
        <button type="button" className="secondary" disabled={page === 0} onClick={() => setPage(page - 1)}
          aria-label="Previous page">‹</button>
        <button type="button" className="secondary" disabled={length < size} onClick={() => setPage(page + 1)}
          aria-label="Next page">›</button>
      </div>
    </nav>
  )
}
