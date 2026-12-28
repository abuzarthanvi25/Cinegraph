// App-wide constants shared by the API client, auth context, router and layout.
// Not secrets: they are names and role lists used in the browser.

// sessionStorage key that holds the JWT.
export const TOKEN_KEY = 'cinegraph.token'

// Browser event fired by the API client when the backend answers 401 for the current token.
export const SESSION_EXPIRED = 'cinegraph:session-expired'

// Roles issued by the backend (JWT "role" claim). The backend enforces access;
// the frontend uses these only to show or hide routes and links.
export const ROLES = ['USER', 'ANALYST', 'ADMIN']
export const ANALYST_ROLES = ['ANALYST', 'ADMIN']
export const ADMIN_ROLES = ['ADMIN']

// MovieLens genre list, used by the catalogue filters.
export const GENRES = [
  'Action', 'Adventure', 'Animation', 'Children', 'Comedy', 'Crime', 'Documentary', 'Drama',
  'Fantasy', 'Film-Noir', 'Horror', 'IMAX', 'Musical', 'Mystery', 'Romance', 'Sci-Fi',
  'Thriller', 'War', 'Western',
]

export const PAGE_SIZE = 20
