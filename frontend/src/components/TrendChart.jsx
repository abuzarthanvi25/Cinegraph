import { CartesianGrid, Legend, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'

// Receives already aggregated values from the API; no analytical computation in React.
export default function TrendChart({ rows, xKey = 'year', series, label = 'Trend chart' }) {
  if (!rows.length) return <p className="notice">No results to chart.</p>
  return (
    <div className="chart-container" role="group" aria-label={label}>
      <ResponsiveContainer width="100%" height={300}>
        <LineChart data={rows} margin={{ top: 12, right: 20, bottom: 8, left: 8 }}>
          <CartesianGrid strokeDasharray="3 3" />
          <XAxis dataKey={xKey} />
          <YAxis />
          <Tooltip />
          <Legend />
          {series.map(item => <Line key={item.key} dataKey={item.key} name={item.label ?? item.key}
            stroke={item.color ?? '#254d80'} connectNulls={false} type="linear" />)}
        </LineChart>
      </ResponsiveContainer>
    </div>
  )
}
