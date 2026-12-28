import { fmt } from './format'

export default function DataTable({ rows, columns }) {
  return (
    <div className="table-scroll">
      <table>
        <thead><tr>{columns.map(([key, label], column) => <th scope="col" key={`${key}-${column}`}>{label}</th>)}</tr></thead>
        <tbody>
          {rows.map((row, index) => (
            <tr key={row.id ?? `${row.genre ?? ''}-${row.year ?? index}`}>
              {columns.map(([key, , render], column) => (
                <td key={`${key}-${column}`}>{render ? render(row[key], row) : typeof row[key] === 'number'
                  ? fmt(row[key]) : row[key] ?? '—'}</td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}
