import { afterEach, beforeEach, test } from 'node:test'
import assert from 'node:assert/strict'
import { apiGet, request, query, ApiError } from '../src/api/client.js'
import { TOKEN_KEY, SESSION_EXPIRED } from '../src/constants.js'

const original = globalThis.fetch
let store
beforeEach(() => {
  store = new Map()
  Object.defineProperty(globalThis, 'sessionStorage', { configurable: true, value: {
    getItem: key => store.get(key) ?? null,
    setItem: (key, value) => store.set(key, value),
    removeItem: key => store.delete(key),
  } })
  globalThis.window = new EventTarget()
})
afterEach(() => { globalThis.fetch = original })

test('relative request attaches JWT and serializes JSON', async () => {
  sessionStorage.setItem(TOKEN_KEY, 'token-a')
  globalThis.fetch = async (url, options) => {
    assert.equal(url, '/api/users/me/ratings/1')
    assert.equal(options.method, 'PUT')
    assert.equal(options.headers.Authorization, 'Bearer token-a')
    assert.equal(options.headers['Content-Type'], 'application/json')
    assert.deepEqual(JSON.parse(options.body), { rating: 4.5 })
    return new Response('{"graphPending":false}')
  }
  assert.deepEqual(await request('/users/me/ratings/1', { method: 'PUT', body: { rating: 4.5 } }),
    { graphPending: false })
})

test('anonymous login is not sent the old token; empty success is null', async () => {
  sessionStorage.setItem(TOKEN_KEY, 'old')
  globalThis.fetch = async (_, options) => {
    assert.equal(options.headers.Authorization, undefined)
    return new Response(null, { status: 204 })
  }
  assert.equal(await request('/auth/login', { method: 'POST', token: null }), null)
})

test('401 expires only the matching session; 403 preserves it', async () => {
  sessionStorage.setItem(TOKEN_KEY, 'active')
  let expired = 0
  window.addEventListener(SESSION_EXPIRED, () => expired++)
  globalThis.fetch = async () => new Response('{"error":"Forbidden"}', { status: 403 })
  await assert.rejects(apiGet('/admin/health'), error => error instanceof ApiError && error.status === 403)
  assert.equal(sessionStorage.getItem(TOKEN_KEY), 'active')
  globalThis.fetch = async () => new Response('{"error":"Expired"}', { status: 401 })
  await assert.rejects(apiGet('/users/me'), /Expired/)
  assert.equal(sessionStorage.getItem(TOKEN_KEY), null)
  assert.equal(expired, 1)
})

test('a delayed 401 cannot remove a new login', async () => {
  sessionStorage.setItem(TOKEN_KEY, 'old')
  globalThis.fetch = async () => {
    sessionStorage.setItem(TOKEN_KEY, 'new')
    return new Response('Unauthorized', { status: 401 })
  }
  await assert.rejects(apiGet('/users/me'), /HTTP 401/)
  assert.equal(sessionStorage.getItem(TOKEN_KEY), 'new')
})

test('non-JSON errors and malformed success responses have readable messages', async () => {
  globalThis.fetch = async () => new Response('<html>bad gateway</html>', { status: 502 })
  await assert.rejects(apiGet('/health'), /HTTP 502/)
  globalThis.fetch = async () => new Response('<html>unexpected</html>')
  await assert.rejects(apiGet('/health'), /Expected a JSON response/)
  await assert.rejects(apiGet('https://example.com'), /API path/)
})

test('query preserves zero, false, repeated genres and reserved characters', () => {
  const params = new URLSearchParams(query({ page: 0, flag: false, genres: ['Drama', 'Sci-Fi'],
    q: 'a & b', blank: '', absent: null }))
  assert.equal(params.get('page'), '0')
  assert.equal(params.get('flag'), 'false')
  assert.deepEqual(params.getAll('genres'), ['Drama', 'Sci-Fi'])
  assert.equal(params.get('q'), 'a & b')
  assert.equal(params.has('blank'), false)
  assert.equal(params.has('absent'), false)
})
