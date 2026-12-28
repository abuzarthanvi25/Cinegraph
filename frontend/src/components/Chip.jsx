export default function Chip({ children, selected = false, onClick, onRemove }) {
  if (onRemove) {
    return <button type="button" className="chip" onClick={onRemove} aria-label={`Remove ${children}`}>{children} ×</button>
  }
  if (onClick) {
    return <button type="button" className={`chip${selected ? ' selected' : ''}`}
      aria-pressed={selected} onClick={onClick}>{children}</button>
  }
  return <span className="chip">{children}</span>
}
