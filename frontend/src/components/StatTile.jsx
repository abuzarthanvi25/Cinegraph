export default function StatTile({ label, value, detail }) {
  return (
    <div className="stat-tile">
      <small>{label}</small>
      <strong>{value ?? '—'}</strong>
      {detail && <span>{detail}</span>}
    </div>
  )
}
