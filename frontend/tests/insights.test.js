import { afterEach, beforeEach, test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { ApiError } from '../src/api/client.js'
import {
  getCasting,
  getDemandTrend,
  getSupplyGap,
  getTalent,
  getUnderDiscovered,
} from '../src/api/insights.js'
import {
  DEFAULT_TREND_GENRES,
  TREND_COLORS,
  formatGrowth,
  formatLift,
  pivotTrendRows,
  summarizeInsights,
} from '../src/components/analyticsHelpers.js'
import { fmt } from '../src/components/format.js'
import { ANALYST_ROLES, TOKEN_KEY } from '../src/constants.js'
import { allowed } from '../src/context/session.js'

const originalFetch = globalThis.fetch
let calls
let store

beforeEach(() => {
  calls = []
  store = new Map()
  Object.defineProperty(globalThis, 'sessionStorage', {
    configurable: true,
    value: {
      getItem: key => store.get(key) ?? null,
      setItem: (key, value) => store.set(key, value),
      removeItem: key => store.delete(key),
    },
  })
  globalThis.window = new EventTarget()
  globalThis.fetch = async (url, options) => {
    calls.push({ url, options })
    return new Response('[]')
  }
})

afterEach(() => {
  globalThis.fetch = originalFetch
})

test('getDemandTrend encodes repeated genres, omits empty params and forwards abort signal', async () => {
  const controller = new AbortController()
  await getDemandTrend(
    { genres: ['Drama', 'Sci-Fi'], from: 2000, to: 2026 },
    { signal: controller.signal },
  )
  await getDemandTrend({ genres: [] })
  await getDemandTrend()

  assert.equal(calls[0].url, '/api/insights/demand-trend?genres=Drama&genres=Sci-Fi&from=2000&to=2026')
  assert.equal(calls[0].options.signal, controller.signal)
  assert.equal(calls[1].url, '/api/insights/demand-trend')
  assert.equal(calls[2].url, '/api/insights/demand-trend')
})

test('getSupplyGap encodes explicit parameters and supports defaults when omitted', async () => {
  await getSupplyGap({ yearFrom: 2010, yearTo: 2024, minTitles: 12 })
  await getSupplyGap()

  assert.deepEqual(
    calls.map(item => item.url),
    [
      '/api/insights/supply-gap?yearFrom=2010&yearTo=2024&minTitles=12',
      '/api/insights/supply-gap',
    ],
  )
})

test('getUnderDiscovered preserves zero maxVotes and supports default parameters', async () => {
  await getUnderDiscovered({ genre: 'Film-Noir', minRatings: 25, maxVotes: 0, limit: 10 })
  await getUnderDiscovered()

  assert.deepEqual(
    calls.map(item => item.url),
    [
      '/api/insights/under-discovered?genre=Film-Noir&minRatings=25&maxVotes=0&limit=10',
      '/api/insights/under-discovered',
    ],
  )
})

test('getTalent encodes role and optional genre while dropping blank genre values', async () => {
  await getTalent({ role: 'DIRECTOR', genre: 'Sci-Fi', yearFrom: 2005, minFilms: 4, limit: 15 })
  await getTalent({ role: 'ACTOR', genre: '', yearFrom: 2000, minFilms: 3, limit: 20 })
  await getTalent()

  assert.deepEqual(
    calls.map(item => item.url),
    [
      '/api/insights/talent?role=DIRECTOR&genre=Sci-Fi&yearFrom=2005&minFilms=4&limit=15',
      '/api/insights/talent?role=ACTOR&yearFrom=2000&minFilms=3&limit=20',
      '/api/insights/talent',
    ],
  )
})

test('getCasting encodes the director id and optional parameters', async () => {
  await getCasting('nm0000229', { minShared: 3, limit: 10 })
  await getCasting('nm/1')

  assert.deepEqual(
    calls.map(item => item.url),
    ['/api/insights/casting/nm0000229?minShared=3&limit=10', '/api/insights/casting/nm%2F1'],
  )
})

test('analytics API functions surface 400 and 403 ApiErrors without dropping session on 403', async () => {
  sessionStorage.setItem(TOKEN_KEY, 'user-jwt')
  globalThis.fetch = async () => new Response('{"error":"Forbidden"}', { status: 403 })
  await assert.rejects(
    getDemandTrend({ from: 2020, to: 2024 }),
    error => error instanceof ApiError && error.status === 403 && error.message === 'Forbidden',
  )
  assert.equal(sessionStorage.getItem(TOKEN_KEY), 'user-jwt')

  globalThis.fetch = async () => new Response('{"error":"Invalid year range"}', { status: 400 })
  await assert.rejects(
    getSupplyGap({ yearFrom: 2026, yearTo: 2000, minTitles: 5 }),
    error => error instanceof ApiError && error.status === 400 && error.message === 'Invalid year range',
  )
})

test('pivotTrendRows builds series, preserves missing calendar years as null and keeps zero ratings', () => {
  const pivoted = pivotTrendRows(
    [
      { genre: 'Comedy', year: 2022, ratings: 0 },
      { genre: 'Drama', year: 2020, ratings: 120 },
      { genre: 'Drama', year: 2022, ratings: 180 },
      { genre: 'Comedy', year: 2020, ratings: null },
    ],
    ['Drama', 'Comedy', 'Sci-Fi'],
  )

  assert.deepEqual(pivoted.series, [
    { key: 'Drama', label: 'Drama', color: TREND_COLORS[0] },
    { key: 'Comedy', label: 'Comedy', color: TREND_COLORS[1] },
    { key: 'Sci-Fi', label: 'Sci-Fi', color: TREND_COLORS[2] },
  ])
  assert.deepEqual(pivoted.rows, [
    { year: 2020, Drama: 120, Comedy: null, 'Sci-Fi': null },
    { year: 2021, Drama: null, Comedy: null, 'Sci-Fi': null },
    { year: 2022, Drama: 180, Comedy: 0, 'Sci-Fi': null },
  ])
})

test('pivotTrendRows preserves calendar gaps across full 1800-2100 bounds and drops out-of-range years', () => {
  const pivoted = pivotTrendRows([
    { genre: 'Drama', year: 2101, ratings: 99 },
    { genre: 'Drama', year: 2100, ratings: 5 },
    { genre: 'Drama', year: 1799, ratings: 88 },
    { genre: 'Drama', year: 1800, ratings: 2 },
  ])

  assert.equal(pivoted.rows.length, 301)
  assert.deepEqual(pivoted.rows[0], { year: 1800, Drama: 2 })
  assert.deepEqual(pivoted.rows[150], { year: 1950, Drama: null })
  assert.deepEqual(pivoted.rows[300], { year: 2100, Drama: 5 })
  assert.deepEqual(pivoted.series, [{ key: 'Drama', label: 'Drama', color: TREND_COLORS[0] }])
})

test('pivotTrendRows handles empty and malformed inputs cleanly', () => {
  assert.deepEqual(pivotTrendRows([], DEFAULT_TREND_GENRES), { rows: [], series: [] })
  assert.deepEqual(pivotTrendRows(null), { rows: [], series: [] })
  assert.deepEqual(
    pivotTrendRows([
      null,
      { genre: '', year: 2020, ratings: 10 },
      { genre: 'Drama', year: '2020.5', ratings: 10 },
      { genre: 'Drama', year: Number.NaN, ratings: 10 },
    ]),
    { rows: [], series: [] },
  )
})

test('summarizeInsights derives positive/negative growth, supply peak and highest-lift discovery', () => {
  const result = summarizeInsights({
    trendRows: [
      { genre: 'Drama', year: 2023, ratings: 100, growthPct: 50.0 },
      { genre: 'Sci-Fi', year: 2024, ratings: 200, growthPct: 14.2 },
      { genre: 'Drama', year: 2024, ratings: 110, growthPct: 3.1 },
      { genre: 'Comedy', year: 2024, ratings: 90, growthPct: -6.1 },
    ],
    supplyRows: [
      { genre: 'Action', titles: 100, ratings: 5000, ratingsPerTitle: 50, avgRating: 3.4 },
      { genre: 'Animation', titles: 20, ratings: 1666, ratingsPerTitle: 83.3, avgRating: 3.62 },
    ],
    discoveryRows: [
      { id: 1, title: 'Quiet Gem', avgRating: 4.1, ratings: 50, imdbVotes: 2400, genreAverage: 3.5, lift: 0.6 },
      { id: 2, title: 'Glass Orchard', avgRating: 4.24, ratings: 90, imdbVotes: 3910, genreAverage: 3.5, lift: 0.74 },
    ],
    discoveryGenre: 'Drama',
  })

  assert.equal(result.fastestGrowing.label, 'Fastest-growing genre, 2024')
  assert.equal(result.fastestGrowing.value, 'Sci-Fi')
  assert.equal(result.fastestGrowing.detail, '+14.2% ratings vs 2023')
  assert.equal(result.fastestGrowing.tone, 'positive')

  assert.equal(result.steepestDecline.label, 'Steepest decline, 2024')
  assert.equal(result.steepestDecline.value, 'Comedy')
  assert.equal(result.steepestDecline.detail, '-6.1% ratings vs 2023')
  assert.equal(result.steepestDecline.tone, 'negative')

  assert.equal(result.mostDemanded.value, 'Animation')
  assert.equal(
    result.mostDemanded.detail,
    `${fmt(83.3)} ratings per title · ${fmt(20)} titles`,
  )

  assert.equal(result.topUnderDiscovered.label, 'Top under-discovered (Drama)')
  assert.equal(result.topUnderDiscovered.value, 'Glass Orchard')
  assert.equal(
    result.topUnderDiscovered.detail,
    `+0.74 above genre avg · ${fmt(3910)} IMDb votes`,
  )
  assert.equal(result.topUnderDiscovered.tone, 'positive')
})

test('summarizeInsights does not fall back to an older year when the latest year lacks YoY comparison', () => {
  const result = summarizeInsights({
    trendRows: [
      { genre: 'Drama', year: 2021, ratings: 10, growthPct: null },
      { genre: 'Drama', year: 2022, ratings: 20, growthPct: 100.0 },
      { genre: 'Comedy', year: 2022, ratings: 5, growthPct: -50.0 },
      { genre: 'Drama', year: 2024, ratings: 15, growthPct: null },
    ],
  })

  assert.deepEqual(result.fastestGrowing, {
    label: 'Fastest-growing genre, 2024',
    value: '—',
    detail: 'No 2023 comparison available',
    tone: 'neutral',
  })
  assert.deepEqual(result.steepestDecline, {
    label: 'Steepest decline, 2024',
    value: '—',
    detail: 'No 2023 comparison available',
    tone: 'neutral',
  })
})

test('summarizeInsights handles one-sided growth, empty arrays and null fields honestly', () => {
  const allPositive = summarizeInsights({
    trendRows: [{ genre: 'Drama', year: 2024, ratings: 30, growthPct: 12.5 }],
    supplyRows: [{ genre: 'War', titles: 5, ratings: 0, ratingsPerTitle: null, avgRating: null }],
    discoveryRows: [{ id: 7, title: 'Missing Lift', lift: null, imdbVotes: null }],
  })

  assert.equal(allPositive.fastestGrowing.value, 'Drama')
  assert.equal(allPositive.steepestDecline.value, '—')
  assert.equal(allPositive.steepestDecline.detail, 'No declining genre in 2024')
  assert.equal(allPositive.mostDemanded.value, '—')
  assert.equal(allPositive.topUnderDiscovered.value, '—')

  const empty = summarizeInsights()
  assert.equal(empty.fastestGrowing.value, '—')
  assert.equal(empty.steepestDecline.value, '—')
  assert.equal(empty.mostDemanded.value, '—')
  assert.equal(empty.topUnderDiscovered.value, '—')
})

test('formatGrowth and formatLift handle positive, negative, zero, null and non-finite values', () => {
  assert.equal(formatGrowth(14.24), '+14.2%')
  assert.equal(formatGrowth(-6.14), '-6.1%')
  assert.equal(formatGrowth(0), '0.0%')
  assert.equal(formatGrowth(-0.01), '0.0%')
  assert.equal(formatGrowth(null), '—')
  assert.equal(formatGrowth(undefined), '—')
  assert.equal(formatGrowth(''), '—')
  assert.equal(formatGrowth(Number.NaN), '—')
  assert.equal(formatGrowth(Infinity), '—')

  assert.equal(formatLift(0.744), '+0.74')
  assert.equal(formatLift(-0.256), '-0.26')
  assert.equal(formatLift(0), '0.00')
  assert.equal(formatLift(-0.001), '0.00')
  assert.equal(formatLift(null), '—')
  assert.equal(formatLift(undefined), '—')
  assert.equal(formatLift(Number.NaN), '—')
  assert.equal(formatLift(-Infinity), '—')
})

test('/insights and /talent routes remain guarded by ANALYST_ROLES and lazy-loaded', () => {
  assert.deepEqual(ANALYST_ROLES, ['ANALYST', 'ADMIN'])
  assert.equal(allowed('ANALYST', ANALYST_ROLES), true)
  assert.equal(allowed('ADMIN', ANALYST_ROLES), true)
  assert.equal(allowed('USER', ANALYST_ROLES), false)
  assert.equal(allowed(null, ANALYST_ROLES), false)

  const appSource = readFileSync(new URL('../src/App.jsx', import.meta.url), 'utf8')
  assert.match(appSource, /lazy\(\(\)\s*=>\s*import\('\.\/pages\/InsightsPage'\)\)/)
  assert.match(appSource, /lazy\(\(\)\s*=>\s*import\('\.\/pages\/TalentPage'\)\)/)
  assert.match(
    appSource,
    /path="\/insights"[\s\S]*?<Guard roles=\{ANALYST_ROLES\}>[\s\S]*?<InsightsPage\s*\/>/,
  )
  assert.match(
    appSource,
    /path="\/talent"[\s\S]*?<Guard roles=\{ANALYST_ROLES\}>[\s\S]*?<TalentPage\s*\/>/,
  )
})
