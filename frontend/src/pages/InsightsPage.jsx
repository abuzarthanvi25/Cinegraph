import { useEffect, useRef, useState } from 'react'
import { getDemandTrend, getSupplyGap, getUnderDiscovered } from '../api/insights'
import { PageHeader, StatTile, useLoad } from '../components/Shared'
import DemandTrendPanel from '../components/DemandTrendPanel'
import SupplyGapPanel from '../components/SupplyGapPanel'
import UnderDiscoveredPanel from '../components/UnderDiscoveredPanel'
import { DEFAULT_TREND_GENRES, summarizeInsights } from '../components/analyticsHelpers'

const DEFAULT_TREND_FILTERS = {
  genres: DEFAULT_TREND_GENRES,
  from: 2000,
  to: 2026,
}

const DEFAULT_SUPPLY_FILTERS = {
  yearFrom: 2000,
  yearTo: 2026,
  minTitles: 5,
}

const DEFAULT_DISCOVERY_FILTERS = {
  genre: 'Drama',
  minRatings: 20,
  maxVotes: 10000,
  limit: 20,
}

function kpiForState(state, computed, { loadingLabel, errorDetail }) {
  if (state.loading) {
    return {
      label: loadingLabel,
      value: '…',
      detail: 'Updating for current filters…',
      tone: 'neutral',
    }
  }
  if (state.error) {
    return {
      label: loadingLabel,
      value: '—',
      detail: errorDetail,
      tone: 'neutral',
    }
  }
  return computed
}

// Analyst Insights dashboard (Queries A, B and C — MongoDB-only endpoints).
export default function InsightsPage() {
  const [trendFilters, setTrendFilters] = useState(DEFAULT_TREND_FILTERS)
  const [supplyFilters, setSupplyFilters] = useState(DEFAULT_SUPPLY_FILTERS)
  const [discoveryFilters, setDiscoveryFilters] = useState(DEFAULT_DISCOVERY_FILTERS)

  // AbortController per panel cancels in-flight HTTP requests when filters change or the page unmounts.
  const controllers = useRef({ trend: null, supply: null, discovery: null })

  useEffect(() => {
    const active = controllers.current
    return () => {
      active.trend?.abort()
      active.supply?.abort()
      active.discovery?.abort()
    }
  }, [])

  function fetchWithAbort(key, fetcher) {
    controllers.current[key]?.abort()
    const controller = new AbortController()
    controllers.current[key] = controller
    return fetcher(controller.signal)
  }

  const trendGenresKey = trendFilters.genres.join('|')

  const trendState = useLoad(
    () => fetchWithAbort('trend', signal => getDemandTrend(trendFilters, { signal })),
    [trendGenresKey, trendFilters.from, trendFilters.to],
  )

  const supplyState = useLoad(
    () => fetchWithAbort('supply', signal => getSupplyGap(supplyFilters, { signal })),
    [supplyFilters.yearFrom, supplyFilters.yearTo, supplyFilters.minTitles],
  )

  const discoveryState = useLoad(
    () => fetchWithAbort('discovery', signal => getUnderDiscovered(discoveryFilters, { signal })),
    [
      discoveryFilters.genre,
      discoveryFilters.minRatings,
      discoveryFilters.maxVotes,
      discoveryFilters.limit,
    ],
  )

  const summary = summarizeInsights({
    trendRows: trendState.data ?? [],
    supplyRows: supplyState.data ?? [],
    discoveryRows: discoveryState.data ?? [],
    discoveryGenre: discoveryFilters.genre,
  })

  const kpis = [
    kpiForState(trendState, summary.fastestGrowing, {
      loadingLabel: 'Fastest-growing genre',
      errorDetail: 'Demand trend unavailable',
    }),
    kpiForState(trendState, summary.steepestDecline, {
      loadingLabel: 'Steepest decline',
      errorDetail: 'Demand trend unavailable',
    }),
    kpiForState(supplyState, summary.mostDemanded, {
      loadingLabel: 'Most demand per title',
      errorDetail: 'Supply gap unavailable',
    }),
    kpiForState(discoveryState, summary.topUnderDiscovered, {
      loadingLabel: `Top under-discovered (${discoveryFilters.genre})`,
      errorDetail: 'Under-discovered titles unavailable',
    }),
  ]

  return (
    <div className="insights-page">
      <PageHeader
        title="Insights"
        description="Where audience demand is going, where the catalogue is thin, and which titles outperform their genre."
        action={<span className="source">MongoDB analytics · Queries A–C</span>}
      />

      <section className="kpi-grid" aria-label="Dashboard summary metrics">
        {kpis.map((kpi, index) => (
          <div key={index} className={`kpi-card kpi-${kpi.tone}`}>
            <StatTile label={kpi.label} value={kpi.value} detail={kpi.detail} />
          </div>
        ))}
      </section>

      <div className="insights-grid">
        <DemandTrendPanel
          applied={trendFilters}
          defaults={DEFAULT_TREND_FILTERS}
          state={trendState}
          onApply={setTrendFilters}
        />
        <SupplyGapPanel
          applied={supplyFilters}
          defaults={DEFAULT_SUPPLY_FILTERS}
          state={supplyState}
          onApply={setSupplyFilters}
        />
      </div>

      <UnderDiscoveredPanel
        applied={discoveryFilters}
        defaults={DEFAULT_DISCOVERY_FILTERS}
        state={discoveryState}
        onApply={setDiscoveryFilters}
      />
    </div>
  )
}
