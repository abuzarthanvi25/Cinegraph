export default function Status({ state, children, empty = 'No results found.' }) {
  if (state.loading) return <p className="notice" role="status">Loading…</p>
  if (state.error) {
    return (
      <div className="notice error" role="alert">
        {state.error} <button type="button" className="quiet" onClick={state.reload}>Retry</button>
      </div>
    )
  }
  if (Array.isArray(state.data) && !state.data.length) {
    return <><p className="notice">{empty}</p>{children([])}</>
  }
  return children(state.data)
}
