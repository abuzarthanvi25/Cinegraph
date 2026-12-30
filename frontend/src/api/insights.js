import { request, query } from './client.js'

function buildUrl(path, params) {
  const qs = query(params)
  return qs ? `${path}?${qs}` : path
}

// Query A: genre demand trend over calendar years (defaults: all genres, from=2000, to=2026).
export function getDemandTrend({ genres, from, to } = {}, options) {
  return request(buildUrl('/insights/demand-trend', { genres, from, to }), options)
}

// Query B: genre supply gap for a release-year window (defaults: yearFrom=2000, yearTo=2026, minTitles=5).
export function getSupplyGap({ yearFrom, yearTo, minTitles } = {}, options) {
  return request(buildUrl('/insights/supply-gap', { yearFrom, yearTo, minTitles }), options)
}

// Query C: under-discovered titles above genre avg (defaults: genre="Drama", minRatings=20, maxVotes=10000, limit=20).
export function getUnderDiscovered({ genre, minRatings, maxVotes, limit } = {}, options) {
  return request(buildUrl('/insights/under-discovered', { genre, minRatings, maxVotes, limit }), options)
}

// Query D: actor or director performance ranking (defaults: role="ACTOR", genre=all, yearFrom=2000, minFilms=3, limit=20).
export function getTalent({ role, genre, yearFrom, minFilms, limit } = {}, options) {
  return request(buildUrl('/insights/talent', { role, genre, yearFrom, minFilms, limit }), options)
}

// Graph query 3: casting suggestions for a director (defaults: minShared=2, limit=20).
export function getCasting(directorId, { minShared, limit } = {}, options) {
  return request(buildUrl(`/insights/casting/${encodeURIComponent(directorId)}`, { minShared, limit }), options)
}
