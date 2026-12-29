import { fmt } from './format.js'

// Consistent editorial palette for multi-genre trend lines (aligned with Mock-up 08).
export const TREND_COLORS = [
  '#2d62a3',
  '#d96b38',
  '#26896b',
  '#e0a22d',
  '#7b5aa6',
  '#c24d6b',
  '#2c8fa3',
  '#6b7d3b',
]

export const DEFAULT_TREND_GENRES = ['Drama', 'Comedy', 'Thriller', 'Sci-Fi']

// Matches backend Inputs.range(1800, 2100) so missing calendar years are always
// preserved across the entire supported year span without silently dropping gaps.
const MIN_SUPPORTED_YEAR = 1800
const MAX_SUPPORTED_YEAR = 2100

// Formats a year-over-year percentage change (e.g. +14.2%, -6.1%, 0.0%, or "—" when null).
export function formatGrowth(value) {
  const number = toFiniteNumber(value)
  if (number === null) return '—'
  if (Math.abs(number) < 0.05) return '0.0%'
  return `${number > 0 ? '+' : ''}${number.toFixed(1)}%`
}

// Formats a rating lift above the weighted genre average (e.g. +0.74, 0.00, or "—" when null).
export function formatLift(value) {
  const number = toFiniteNumber(value)
  if (number === null) return '—'
  if (Math.abs(number) < 0.005) return '0.00'
  return `${number > 0 ? '+' : ''}${number.toFixed(2)}`
}

// Pivots already-aggregated Query A rows [{ genre, year, ratings, ... }] into the shape
// expected by TrendChart: { rows: [{ year, Drama: 120, ... }], series: [{ key, label, color }] }.
// Always fills every missing calendar year between minYear and maxYear (within 1800–2100) with
// null so Recharts (connectNulls={false}) breaks lines across gaps on a sorted year axis.
export function pivotTrendRows(inputRows = [], selectedGenres = []) {
  if (!Array.isArray(inputRows) || inputRows.length === 0) {
    return { rows: [], series: [] }
  }

  const byYear = new Map()
  const presentGenres = new Set()
  let minYear = Infinity
  let maxYear = -Infinity

  for (const row of inputRows) {
    const year = toSupportedYear(row?.year)
    if (year === null || !row?.genre) continue
    if (year < minYear) minYear = year
    if (year > maxYear) maxYear = year
    presentGenres.add(row.genre)
    if (!byYear.has(year)) byYear.set(year, new Map())
    byYear.get(year).set(row.genre, toFiniteNumber(row.ratings))
  }

  const genreList = resolveSeriesGenres(presentGenres, selectedGenres)
  if (!Number.isFinite(minYear) || genreList.length === 0) {
    return { rows: [], series: [] }
  }

  const years = buildYearAxis(minYear, maxYear)
  const rows = years.map(year => {
    const values = byYear.get(year)
    const point = { year }
    for (const genre of genreList) {
      const value = values?.get(genre)
      point[genre] = value === undefined ? null : value
    }
    return point
  })

  const series = genreList.map((genre, index) => ({
    key: genre,
    label: genre,
    color: TREND_COLORS[index % TREND_COLORS.length],
  }))

  return { rows, series }
}

// Derives the four Insights dashboard KPI cards strictly from already-aggregated API responses.
export function summarizeInsights({
  trendRows = [],
  supplyRows = [],
  discoveryRows = [],
  discoveryGenre = '',
} = {}) {
  const safeTrend = Array.isArray(trendRows) ? trendRows : []
  const safeSupply = Array.isArray(supplyRows) ? supplyRows : []
  const safeDiscovery = Array.isArray(discoveryRows) ? discoveryRows : []

  const { fastestGrowing, steepestDecline } = summarizeGrowth(safeTrend)
  const mostDemanded = summarizeSupply(safeSupply)
  const topUnderDiscovered = summarizeDiscovery(safeDiscovery, discoveryGenre)

  return { fastestGrowing, steepestDecline, mostDemanded, topUnderDiscovered }
}

function toFiniteNumber(value) {
  if (value === null || value === undefined || value === '') return null
  const number = Number(value)
  return Number.isFinite(number) ? number : null
}

function toSupportedYear(value) {
  const year = toFiniteNumber(value)
  if (year === null || !Number.isInteger(year)) return null
  if (year < MIN_SUPPORTED_YEAR || year > MAX_SUPPORTED_YEAR) return null
  return year
}

function resolveSeriesGenres(presentGenres, selectedGenres) {
  if (Array.isArray(selectedGenres) && selectedGenres.length > 0) {
    return [...new Set(selectedGenres.filter(Boolean))]
  }
  return [...presentGenres].sort((a, b) => a.localeCompare(b))
}

function buildYearAxis(minYear, maxYear) {
  const years = []
  for (let year = minYear; year <= maxYear; year += 1) {
    years.push(year)
  }
  return years
}

// Evaluates growth strictly on the latest calendar year present in the filtered trend rows.
// Never falls back to an older year when the latest year lacks a prior-calendar-year comparison.
function summarizeGrowth(trendRows) {
  const validRows = []
  for (const row of trendRows) {
    const year = toSupportedYear(row?.year)
    if (year !== null && row?.genre) {
      validRows.push({ ...row, year })
    }
  }

  if (validRows.length === 0) {
    return {
      fastestGrowing: {
        label: 'Fastest-growing genre',
        value: '—',
        detail: 'No trend data available',
        tone: 'neutral',
      },
      steepestDecline: {
        label: 'Steepest decline',
        value: '—',
        detail: 'No trend data available',
        tone: 'neutral',
      },
    }
  }

  const latestYear = Math.max(...validRows.map(row => row.year))
  const inLatestComparable = validRows
    .filter(row => row.year === latestYear && toFiniteNumber(row.growthPct) !== null)
    .sort((a, b) => a.genre.localeCompare(b.genre))

  if (inLatestComparable.length === 0) {
    return {
      fastestGrowing: {
        label: `Fastest-growing genre, ${latestYear}`,
        value: '—',
        detail: `No ${latestYear - 1} comparison available`,
        tone: 'neutral',
      },
      steepestDecline: {
        label: `Steepest decline, ${latestYear}`,
        value: '—',
        detail: `No ${latestYear - 1} comparison available`,
        tone: 'neutral',
      },
    }
  }

  let best = null
  let worst = null
  for (const row of inLatestComparable) {
    const growth = toFiniteNumber(row.growthPct)
    if (growth > 0 && (!best || growth > toFiniteNumber(best.growthPct))) best = row
    if (growth < 0 && (!worst || growth < toFiniteNumber(worst.growthPct))) worst = row
  }

  return {
    fastestGrowing: best
      ? {
          label: `Fastest-growing genre, ${latestYear}`,
          value: best.genre,
          detail: `${formatGrowth(best.growthPct)} ratings vs ${latestYear - 1}`,
          tone: 'positive',
        }
      : {
          label: `Fastest-growing genre, ${latestYear}`,
          value: '—',
          detail: `No positive YoY growth in ${latestYear}`,
          tone: 'neutral',
        },
    steepestDecline: worst
      ? {
          label: `Steepest decline, ${latestYear}`,
          value: worst.genre,
          detail: `${formatGrowth(worst.growthPct)} ratings vs ${latestYear - 1}`,
          tone: 'negative',
        }
      : {
          label: `Steepest decline, ${latestYear}`,
          value: '—',
          detail: `No declining genre in ${latestYear}`,
          tone: 'neutral',
        },
  }
}

function summarizeSupply(supplyRows) {
  const valid = supplyRows.filter(row => row?.genre && toFiniteNumber(row?.ratingsPerTitle) !== null)
  if (valid.length === 0) {
    return {
      label: 'Most demand per title',
      value: '—',
      detail: 'No matching genres',
      tone: 'neutral',
    }
  }

  const ordered = [...valid].sort((a, b) => a.genre.localeCompare(b.genre))
  let top = ordered[0]
  for (const row of ordered) {
    if (toFiniteNumber(row.ratingsPerTitle) > toFiniteNumber(top.ratingsPerTitle)) top = row
  }

  return {
    label: 'Most demand per title',
    value: top.genre,
    detail: `${fmt(top.ratingsPerTitle)} ratings per title · ${fmt(top.titles)} titles`,
    tone: 'neutral',
  }
}

function summarizeDiscovery(discoveryRows, discoveryGenre) {
  const label = discoveryGenre ? `Top under-discovered (${discoveryGenre})` : 'Top under-discovered'
  const valid = discoveryRows.filter(row => row?.title && toFiniteNumber(row?.lift) !== null)
  if (valid.length === 0) {
    return {
      label,
      value: '—',
      detail: 'No matching titles',
      tone: 'neutral',
    }
  }

  const ordered = [...valid].sort((a, b) => a.title.localeCompare(b.title))
  let top = ordered[0]
  for (const row of ordered) {
    if (toFiniteNumber(row.lift) > toFiniteNumber(top.lift)) top = row
  }

  return {
    label,
    value: top.title,
    detail: `${formatLift(top.lift)} above genre avg · ${fmt(top.imdbVotes)} IMDb votes`,
    tone: 'positive',
  }
}
