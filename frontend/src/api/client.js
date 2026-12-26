// One entry point for HTTP; all URLs remain relative for the VM deployment.
export async function request(path, { method = 'GET', body, token = sessionStorage.getItem('cinegraph.token') } = {}) {
  const headers = {}
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  if (token) headers.Authorization = `Bearer ${token}`
  const res = await fetch(`/api${path}`, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) })
  const raw = await res.text()
  const data = raw ? JSON.parse(raw) : null
  if (!res.ok) throw new Error(data?.error || `HTTP ${res.status}`)
  return data
}
export const apiGet = path => request(path)
export function query(values) {
  return new URLSearchParams(Object.entries(values).filter(([, value]) => value !== '' && value !== null && value !== undefined)).toString()
}
