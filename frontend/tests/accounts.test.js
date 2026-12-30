import test from 'node:test'
import assert from 'node:assert/strict'
import { editAccount, ratings, rate, removeRating, deleteAccount } from '../src/api/accounts.js'

test('account and rating endpoints send the intended methods and body', async () => {
  const calls = []
  const oldFetch = globalThis.fetch
  const oldStorage = globalThis.sessionStorage
  globalThis.sessionStorage = { getItem: () => 'token' }
  globalThis.fetch = async (url, options) => {
    calls.push({ url, method: options.method, body: options.body })
    return new Response('{}', { status: 200, headers: { 'Content-Type': 'application/json' } })
  }
  try {
    await editAccount({ username: 'test', currentPassword: 'password' })
    await ratings({ page: 0, size: 20 })
    await rate(42, 4.5)
    await removeRating(42)
    await deleteAccount()
    assert.equal(calls[0].method, 'PUT')
    assert.equal(calls[1].url, '/api/users/me/ratings?page=0&size=20')
    assert.equal(calls[2].url, '/api/users/me/ratings/42')
    assert.deepEqual(JSON.parse(calls[2].body), { rating: 4.5 })
    assert.equal(calls[3].method, 'DELETE')
    assert.equal(calls[4].url, '/api/users/me')
  } finally {
    globalThis.fetch = oldFetch
    globalThis.sessionStorage = oldStorage
  }
})
