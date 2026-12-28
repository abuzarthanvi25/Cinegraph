export const ROLES = ['USER', 'ANALYST', 'ADMIN']

// Decoding is for UI expiry/role handling only, not signature verification.
// Spring Security is the authority for access to all API endpoints.
export function tokenClaims(token, now = Date.now()) {
  try {
    const parts = token.split('.')
    if (parts.length !== 3) return null
    const base64 = parts[1].replace(/-/g, '+').replace(/_/g, '/')
    const bytes = Uint8Array.from(atob(base64), char => char.charCodeAt(0))
    const claims = JSON.parse(new TextDecoder().decode(bytes))
    if (typeof claims.sub !== 'string' || !claims.sub.trim() || !ROLES.includes(claims.role) ||
        !Number.isFinite(claims.exp) || claims.exp * 1000 <= now) return null
    return claims
  } catch {
    return null
  }
}

export function allowed(role, roles = ROLES) {
  return ROLES.includes(role) && roles.includes(role)
}
