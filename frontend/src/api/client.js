// Every backend call goes through here. Relative URLs only (AGENTS.md §6).
export async function apiGet(path) {
  const res = await fetch(`/api${path}`)
  if (!res.ok) {
    // Backend errors come back as { status, error } (AGENTS.md §7)
    const body = await res.json().catch(() => ({}))
    throw new Error(body.error || `HTTP ${res.status}`)
  }
  return res.json()
}
