export default function Pager({ page, setPage, length, size = 20 }) {
  return (
    <nav className="pager" aria-label="Pagination">
      <button type="button" className="secondary" disabled={page === 0} onClick={() => setPage(page - 1)}>
        Previous
      </button>
      <span>Page {page + 1}</span>
      <button type="button" className="secondary" disabled={length < size} onClick={() => setPage(page + 1)}>
        Next
      </button>
    </nav>
  )
}
