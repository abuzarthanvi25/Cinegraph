// Read-only stars for an average (StarRating is the input version).
export default function Stars({ value }) {
  return (
    <span className="stars-display" aria-label={value == null ? 'No ratings' : `${value.toFixed(2)} out of 5`}>
      {Array.from({ length: 5 }, (_, index) => {
        const fill = Math.max(0, Math.min(1, (value ?? 0) - index)) * 100
        return <span key={index} aria-hidden="true" style={{ '--fill': `${fill}%` }}>★</span>
      })}
    </span>
  )
}
