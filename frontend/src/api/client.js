// All HTTP requests use the same origin. Vite proxies /api during development.
export const TOKEN_KEY = 'cinegraph.token'
export const SESSION_EXPIRED = 'cinegraph:session-expired'

export class ApiError extends Error {
  constructor(status, message) {
    super(message)
    this.name = 'ApiError'
    this.status = status
  }
}

export async function request(path, options = {}) {
  const { method = 'GET', body, token = sessionStorage.getItem(TOKEN_KEY), signal } = options
  if (!path.startsWith('/') || path.startsWith('//')) {
    throw new Error('API path must start with a single slash')
  }

  const headers = { Accept: 'application/json' }
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  if (token) headers.Authorization = `Bearer ${token}`

  const response = await fetch(`/api${path}`, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
    signal,
  })
  const raw = await response.text()
  let data = null
  if (raw) {
    try {
      data = JSON.parse(raw)
    } catch {
      if (response.ok) throw new ApiError(response.status, 'Expected a JSON response')
    }
  }

  if (!response.ok) {
    // Do not let a delayed response for an old token clear a newly logged-in session.
    if (response.status === 401 && token && sessionStorage.getItem(TOKEN_KEY) === token) {
      sessionStorage.removeItem(TOKEN_KEY)
      window.dispatchEvent(new Event(SESSION_EXPIRED))
    }
    throw new ApiError(response.status, data?.error || `HTTP ${response.status}`)
  }
  return data
}

export const apiGet = (path, options) => request(path, options)

export function query(values = {}) {
  const params = new URLSearchParams()
  for (const [key, value] of Object.entries(values)) {
    for (const item of Array.isArray(value) ? value : [value]) {
      if (item !== '' && item !== null && item !== undefined) params.append(key, item)
    }
  }
  return params.toString()
}
