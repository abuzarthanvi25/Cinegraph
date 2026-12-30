import { afterEach, beforeEach, test } from 'node:test'
import assert from 'node:assert/strict'
import { getAlsoLiked } from '../src/api/catalogue.js'
import { recommendations, unwatch, watch, watchlist, watchStatus } from '../src/api/accounts.js'
import { splitRoles, splitTitle } from '../src/components/format.js'

const original = globalThis.fetch
let calls

beforeEach(() => {
  calls = []
  Object.defineProperty(globalThis, 'sessionStorage', { configurable: true, value: {
    getItem: () => null, setItem: () => {}, removeItem: () => {},
  } })
  globalThis.fetch = async (url, options) => {
    calls.push([options.method, url])
    return new Response('[]')
  }
})
afterEach(() => { globalThis.fetch = original })

test('also-liked asks for five movies by default', async () => {
  await getAlsoLiked(318)
  await getAlsoLiked(318, 10)
  assert.deepEqual(calls, [['GET', '/api/movies/318/also-liked?limit=5'], ['GET', '/api/movies/318/also-liked?limit=10']])
})

test('watchlist calls use the movie id with GET, POST and DELETE', async () => {
  await watchStatus(1)
  await watch(1)
  await unwatch(1)
  assert.deepEqual(calls, [
    ['GET', '/api/users/me/watchlist/1'],
    ['POST', '/api/users/me/watchlist/1'],
    ['DELETE', '/api/users/me/watchlist/1'],
  ])
})

test('splitTitle separates the trailing year', () => {
  assert.deepEqual(splitTitle('Shawshank Redemption, The (1994)'), { name: 'Shawshank Redemption, The', year: 1994 })
  assert.deepEqual(splitTitle('Untitled'), { name: 'Untitled', year: null })
  assert.deepEqual(splitTitle('1984 (1984)'), { name: '1984', year: 1984 })
})

test('splitRoles puts directors apart from actors and keeps their order', () => {
  const roles = [
    { personId: 'a1', roleType: 'ACTOR' },
    { personId: 'd1', roleType: 'DIRECTOR' },
    { personId: 'a2', roleType: 'ACTOR' },
  ]
  const { directors, actors } = splitRoles(roles)
  assert.deepEqual(directors.map(r => r.personId), ['d1'])
  assert.deepEqual(actors.map(r => r.personId), ['a1', 'a2'])
  assert.deepEqual(splitRoles(), { directors: [], actors: [] })
})

test('watchlist pages and recommendations ask for eight movies by default', async () => {
  await watchlist({ page: 1, size: 5 })
  await recommendations()
  assert.deepEqual(calls, [
    ['GET', '/api/users/me/watchlist?page=1&size=5'],
    ['GET', '/api/users/me/recommendations?limit=8'],
  ])
})
