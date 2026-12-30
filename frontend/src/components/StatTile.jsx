export default function StatTile({ label, value, detail }) {
  return (
    <div className="stat-tile">
      <strong>{value ?? '—'}</strong>
      <small>{label}</small>
      {detail && <span>{detail}</span>}
    </div>
  )
}
