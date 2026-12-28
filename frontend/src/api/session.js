import { request } from './client'

// Contracts for Step 4c. The foundation itself does not implement these endpoints.
export function authenticate(mode, credentials) {
  if (!['login', 'register'].includes(mode)) throw new Error('Unsupported auth mode')
  return request(`/auth/${mode}`, { method: 'POST', body: credentials, token: null })
}

export const me = (options) => request('/users/me', options)
