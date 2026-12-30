export function fmt(value) {
  return value == null ? '—' : Number(value).toLocaleString(undefined, { maximumFractionDigits: 2 })
}

export function message(result) {
  return result?.graphPending
    ? 'Saved in MongoDB. Graph update pending; it will retry automatically.'
    : 'Saved successfully.'
}

// "Toy Story (1995)" -> "TS". The year suffix and punctuation are ignored.
export function initials(text = '') {
  const words = text.replace(/\s*\(\d{4}\)\s*$/, '').match(/[\p{L}\p{N}]+/gu) ?? []
  return words.slice(0, 2).map(word => word[0].toUpperCase()).join('')
}

// "1940–2011", "b. 1968" or "" when the birth year is unknown.
export function lifespan(person) {
  if (person.birthYear && person.deathYear) return `${person.birthYear}–${person.deathYear}`
  if (person.birthYear) return `b. ${person.birthYear}`
  if (person.deathYear) return `d. ${person.deathYear}`
  return ''
}

// Page number from the URL; anything invalid means the first page.
export function toPage(value) {
  const page = Number.parseInt(value, 10)
  return Number.isInteger(page) && page > 0 ? page : 0
}

// "Night Train (1994)" -> { name: "Night Train", year: 1994 }. Titles without a year keep year null.
export function splitTitle(title = '') {
  const match = title.match(/^(.*?)\s*\((\d{4})\)\s*$/)
  return match ? { name: match[1], year: Number(match[2]) } : { name: title, year: null }
}

// Directors are listed above the cast on the movie page.
export function splitRoles(roles = []) {
  return {
    directors: roles.filter(role => role.roleType === 'DIRECTOR'),
    actors: roles.filter(role => role.roleType !== 'DIRECTOR'),
  }
}
