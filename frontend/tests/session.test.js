import { test } from 'node:test'
import assert from 'node:assert/strict'
import { tokenClaims, allowed } from '../src/context/session.js'
import { ADMIN_ROLES, ANALYST_ROLES } from '../src/constants.js'

// Synthetic claims, not signed credentials. The backend verifies the real signature.
function jwt(payload) {
  return `header.${btoa(JSON.stringify(payload)).replace(/=/g, '')}.signature`
}

test('valid unexpired claims are usable for UI role checks', () => {
  assert.deepEqual(tokenClaims(jwt({ sub: 'u1', role: 'ANALYST', exp: 101 }), 100000),
    { sub: 'u1', role: 'ANALYST', exp: 101 })
})

test('expired, malformed, missing subject and unexpected roles are rejected', () => {
  for (const token of [null, 'bad', jwt({ sub: 'u', role: 'USER', exp: 100 }),
    jwt({ role: 'USER', exp: 101 }), jwt({ sub: 'u', role: 'ROOT', exp: 101 })]) {
    assert.equal(tokenClaims(token, 100000), null)
  }
})

test('role hierarchy matches backend route definitions', () => {
  assert.equal(allowed('USER'), true)
  assert.equal(allowed('USER', ANALYST_ROLES), false)
  assert.equal(allowed('ANALYST', ANALYST_ROLES), true)
  assert.equal(allowed('ANALYST', ADMIN_ROLES), false)
  assert.equal(allowed('ADMIN', ANALYST_ROLES), true)
  assert.equal(allowed(null), false)
})
