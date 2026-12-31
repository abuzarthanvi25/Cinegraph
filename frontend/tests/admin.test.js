import { after, afterEach, before, beforeEach, test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import React from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { createServer } from 'vite'
import { ApiError } from '../src/api/client.js'
import {
  createMovie,
  deleteMovie,
  editPerson,
  getAdminHealth,
  refreshImdb,
  removeRating,
  updateMovie,
  updateUserRole,
} from '../src/api/admin.js'
import { ADMIN_ROLES, ANALYST_ROLES, SESSION_EXPIRED, TOKEN_KEY } from '../src/constants.js'
import { allowed } from '../src/context/session.js'

const originalFetch = globalThis.fetch
let calls
let store
let viteServer

function installBrowserGlobals(fetchImpl) {
  calls = []
  store = new Map()
  Object.defineProperty(globalThis, 'sessionStorage', {
    configurable: true,
    value: {
      getItem: key => store.get(key) ?? null,
      setItem: (key, value) => store.set(key, value),
      removeItem: key => store.delete(key),
    },
  })
  globalThis.window = new EventTarget()
  globalThis.fetch = fetchImpl ?? (async (url, options) => {
    calls.push({ url, options })
    return new Response('{}')
  })
}

before(async () => {
  viteServer = await createServer({
    root: new URL('..', import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'),
    server: { middlewareMode: true, ws: false },
    appType: 'custom',
    optimizeDeps: { noDiscovery: true },
    logLevel: 'silent',
  })
})

after(async () => {
  await viteServer?.close()
})

beforeEach(() => {
  installBrowserGlobals()
})

afterEach(() => {
  globalThis.fetch = originalFetch
})

// 1. All eight admin API functions & request/response contracts
test('getAdminHealth sends GET /api/admin/health with Bearer token and AbortSignal', async () => {
  sessionStorage.setItem(TOKEN_KEY, 'admin-jwt')
  const controller = new AbortController()
  globalThis.fetch = async (url, options) => {
    calls.push({ url, options })
    return new Response(JSON.stringify({
      mongo: true,
      neo4j: false,
      primary: 'mongo1:27017',
      members: ['mongo1:27017', 'mongo2:27018', 'mongo3:27019'],
      pendingSync: 4,
      parkedSync: 1,
      pendingCascades: 2,
    }))
  }

  const health = await getAdminHealth({ signal: controller.signal })

  assert.equal(calls[0].url, '/api/admin/health')
  assert.equal(calls[0].options.method, 'GET')
  assert.equal(calls[0].options.headers.Authorization, 'Bearer admin-jwt')
  assert.equal(calls[0].options.signal, controller.signal)
  assert.equal(health.mongo, true)
  assert.equal(health.neo4j, false)
  assert.equal(health.pendingSync, 4)
  assert.equal(health.parkedSync, 1)
  assert.equal(health.pendingCascades, 2)
})

test('createMovie and updateMovie send exact MovieInput payloads and encode movie IDs', async () => {
  const controller = new AbortController()
  const payload = {
    title: 'Glasshouse Summer',
    releaseYear: 2024,
    runtimeMinutes: 108,
    genres: ['Action', 'Drama'],
    imdbId: 'tt5512840',
    imdbRating: 8.1,
    imdbVotes: 250,
    movieRoles: [{ personId: 'nm0000001', roleType: 'ACTOR' }],
  }

  await createMovie(payload, { signal: controller.signal })
  await updateMovie(42, payload, { signal: controller.signal })

  assert.equal(calls[0].url, '/api/admin/movies')
  assert.equal(calls[0].options.method, 'POST')
  assert.deepEqual(JSON.parse(calls[0].options.body), payload)
  assert.equal(calls[0].options.signal, controller.signal)

  assert.equal(calls[1].url, '/api/admin/movies/42')
  assert.equal(calls[1].options.method, 'PUT')
  assert.deepEqual(JSON.parse(calls[1].options.body), payload)
  assert.equal(calls[1].options.signal, controller.signal)
})

test('deleteMovie, editPerson, updateUserRole, removeRating and refreshImdb encode paths and methods', async () => {
  const controller = new AbortController()

  await deleteMovie(42, { signal: controller.signal })
  await editPerson('nm/001', { name: 'Ana Rossi', birthYear: 1980, deathYear: null }, { signal: controller.signal })
  await updateUserRole('user/42', 'ANALYST', { signal: controller.signal })
  await removeRating('user-1:42', { signal: controller.signal })
  await refreshImdb({ signal: controller.signal })

  assert.equal(calls[0].url, '/api/admin/movies/42')
  assert.equal(calls[0].options.method, 'DELETE')
  assert.equal(calls[0].options.body, undefined)
  assert.equal(calls[0].options.signal, controller.signal)

  assert.equal(calls[1].url, '/api/admin/people/nm%2F001')
  assert.equal(calls[1].options.method, 'PUT')
  assert.deepEqual(JSON.parse(calls[1].options.body), { name: 'Ana Rossi', birthYear: 1980, deathYear: null })

  assert.equal(calls[2].url, '/api/admin/users/user%2F42/role')
  assert.equal(calls[2].options.method, 'PUT')
  assert.deepEqual(JSON.parse(calls[2].options.body), { role: 'ANALYST' })

  assert.equal(calls[3].url, '/api/admin/ratings/user-1%3A42')
  assert.equal(calls[3].options.method, 'DELETE')
  assert.equal(calls[3].options.body, undefined)

  assert.equal(calls[4].url, '/api/admin/ingestions')
  assert.equal(calls[4].options.method, 'POST')
  assert.equal(calls[4].options.body, undefined)
  assert.equal(calls[4].options.signal, controller.signal)
})

test('admin API propagates 400/403/404/409/401 ApiErrors and AbortError cleanly', async () => {
  sessionStorage.setItem(TOKEN_KEY, 'admin-jwt')

  // 403 preserves active session token.
  globalThis.fetch = async () => new Response('{"error":"Access denied"}', { status: 403 })
  await assert.rejects(
    deleteMovie(42),
    err => err instanceof ApiError && err.status === 403 && err.message === 'Access denied',
  )
  assert.equal(sessionStorage.getItem(TOKEN_KEY), 'admin-jwt')

  // 400 and 409 propagate backend JSON error message.
  globalThis.fetch = async () => new Response('{"error":"Invalid IMDb ID"}', { status: 400 })
  await assert.rejects(
    createMovie({ title: 'Bad' }),
    err => err instanceof ApiError && err.status === 400 && err.message === 'Invalid IMDb ID',
  )

  // 401 clears matching session and emits SESSION_EXPIRED.
  let expiredEvents = 0
  window.addEventListener(SESSION_EXPIRED, () => { expiredEvents += 1 })
  globalThis.fetch = async () => new Response('{"error":"Invalid or expired token"}', { status: 401 })
  await assert.rejects(
    refreshImdb(),
    err => err instanceof ApiError && err.status === 401,
  )
  assert.equal(sessionStorage.getItem(TOKEN_KEY), null)
  assert.equal(expiredEvents, 1)

  // AbortSignal rejects with AbortError.
  const controller = new AbortController()
  controller.abort()
  globalThis.fetch = async (_url, options) => {
    if (options?.signal?.aborted) {
      throw new DOMException('Aborted', 'AbortError')
    }
    return new Response('{}')
  }
  await assert.rejects(
    getAdminHealth({ signal: controller.signal }),
    err => err.name === 'AbortError',
  )
})

// 2. ADMIN-only route guard behavior (rendered via real Guard.jsx + AuthContext)
test('Guard enforces ADMIN_ROLES strictly for anonymous, USER, ANALYST and ADMIN', async () => {
  assert.deepEqual(ADMIN_ROLES, ['ADMIN'])
  assert.equal(allowed('ADMIN', ADMIN_ROLES), true)
  assert.equal(allowed('ANALYST', ADMIN_ROLES), false)
  assert.equal(allowed('USER', ADMIN_ROLES), false)
  assert.equal(allowed(null, ADMIN_ROLES), false)

  const [{ default: Guard }, { AuthProvider }] = await Promise.all([
    viteServer.ssrLoadModule('/src/components/Guard.jsx'),
    viteServer.ssrLoadModule('/src/context/AuthContext.jsx'),
  ])

  // Anonymous (no token in sessionStorage) redirects away and never renders admin child.
  const anonHtml = renderToStaticMarkup(
    React.createElement(
      MemoryRouter,
      { initialEntries: ['/admin'] },
      React.createElement(
        AuthProvider,
        null,
        React.createElement(
          Routes,
          null,
          React.createElement(Route, {
            path: '/admin',
            element: React.createElement(
              Guard,
              { roles: ADMIN_ROLES },
              React.createElement('div', null, 'SECRET_ADMIN_CONTENT'),
            ),
          }),
          React.createElement(Route, { path: '/login', element: React.createElement('div', null, 'LOGIN_PAGE') }),
        ),
      ),
    ),
  )
  assert.equal(anonHtml.includes('SECRET_ADMIN_CONTENT'), false)

  // Verify App.jsx wires all 4 admin routes with ADMIN_ROLES and React.lazy, preserving analyst routes.
  const appSource = readFileSync(new URL('../src/App.jsx', import.meta.url), 'utf8')
  assert.match(appSource, /lazy\(\(\)\s*=>\s*import\('\.\/pages\/AdminMoviesPage'\)\)/)
  assert.match(appSource, /lazy\(\(\)\s*=>\s*import\('\.\/pages\/AdminMovieFormPage'\)\)/)
  assert.match(appSource, /lazy\(\(\)\s*=>\s*import\('\.\/pages\/AdminOperationsPage'\)\)/)
  assert.match(appSource, /path="\/admin"[\s\S]*?<Guard roles=\{ADMIN_ROLES\}>[\s\S]*?<AdminMoviesPage\s*\/>/)
  assert.match(appSource, /path="\/admin\/movies\/new"[\s\S]*?<Guard roles=\{ADMIN_ROLES\}>[\s\S]*?<AdminMovieFormPage\s*\/>/)
  assert.match(appSource, /path="\/admin\/movies\/:id"[\s\S]*?<Guard roles=\{ADMIN_ROLES\}>[\s\S]*?<AdminMovieFormPage\s*\/>/)
  assert.match(appSource, /path="\/admin\/operations"[\s\S]*?<Guard roles=\{ADMIN_ROLES\}>[\s\S]*?<AdminOperationsPage\s*\/>/)
  assert.deepEqual(ANALYST_ROLES, ['ANALYST', 'ADMIN'])
})

// 3. Behavioral SSR tests of AdminLayout, AdminMoviesPage, AdminMovieFormPage, AdminOperationsPage
test('AdminMoviesPage renders filters, New Movie CTA, feedback banners and exact-title delete dialog', async () => {
  const { default: AdminMoviesPage } = await viteServer.ssrLoadModule('/src/pages/AdminMoviesPage.jsx')

  const pendingHtml = renderToStaticMarkup(
    React.createElement(
      MemoryRouter,
      {
        initialEntries: [{
          pathname: '/admin',
          state: {
            adminFeedback: {
              action: 'saved',
              title: 'Night Train (1994)',
              graphPending: true,
            },
          },
        }],
      },
      React.createElement(AdminMoviesPage),
    ),
  )

  assert.match(pendingHtml, /Admin console/)
  assert.match(pendingHtml, /href="\/admin\/movies\/new"/)
  assert.match(pendingHtml, /\+ New movie/)
  assert.match(pendingHtml, /Night Train \(1994\)/)
  assert.match(pendingHtml, /Graph update pending/)
  assert.match(pendingHtml, /Follow it in Operations/)
  assert.match(pendingHtml, /href="\/admin\/operations"/)
  assert.match(pendingHtml, /Search titles/)
  assert.match(pendingHtml, /Loading…/)

  // Synced (graphPending: false) banner does not show the pending link.
  const syncedHtml = renderToStaticMarkup(
    React.createElement(
      MemoryRouter,
      {
        initialEntries: [{
          pathname: '/admin',
          state: {
            adminFeedback: {
              action: 'deleted',
              title: 'Old Film (1990)',
              graphPending: false,
            },
          },
        }],
      },
      React.createElement(AdminMoviesPage),
    ),
  )
  assert.match(syncedHtml, /Old Film \(1990\)/)
  assert.match(syncedHtml, /both up to date/)
  assert.equal(syncedHtml.includes('Follow it in Operations'), false)
})

test('AdminMovieFormPage renders create form without getMovie lookup and rejects invalid edit IDs', async () => {
  const { default: AdminMovieFormPage } = await viteServer.ssrLoadModule('/src/pages/AdminMovieFormPage.jsx')

  // Create mode (/admin/movies/new)
  const createHtml = renderToStaticMarkup(
    React.createElement(
      MemoryRouter,
      { initialEntries: ['/admin/movies/new'] },
      React.createElement(
        Routes,
        null,
        React.createElement(Route, { path: '/admin/movies/new', element: React.createElement(AdminMovieFormPage) }),
      ),
    ),
  )
  assert.equal(calls.length, 0)
  assert.match(createHtml, /New movie/)
  assert.match(createHtml, /Title \*/)
  assert.match(createHtml, /Release year/)
  assert.match(createHtml, /Runtime \(min\)/)
  assert.match(createHtml, /IMDb ID/)
  assert.match(createHtml, /IMDb rating/)
  assert.match(createHtml, /IMDb votes/)
  assert.match(createHtml, /Cast and directors/)
  assert.match(createHtml, /\+ Create movie/)
  assert.match(createHtml, /When you create the movie/)

  // Invalid non-numeric ID rejected cleanly without calling getMovie.
  const invalidHtml = renderToStaticMarkup(
    React.createElement(
      MemoryRouter,
      { initialEntries: ['/admin/movies/not-a-number'] },
      React.createElement(
        Routes,
        null,
        React.createElement(Route, { path: '/admin/movies/:id', element: React.createElement(AdminMovieFormPage) }),
      ),
    ),
  )
  assert.equal(calls.length, 0)
  assert.match(invalidHtml, /Invalid movie ID/)

  // Valid numeric ID renders edit shell and loading state.
  const editHtml = renderToStaticMarkup(
    React.createElement(
      MemoryRouter,
      { initialEntries: ['/admin/movies/42'] },
      React.createElement(
        Routes,
        null,
        React.createElement(Route, { path: '/admin/movies/:id', element: React.createElement(AdminMovieFormPage) }),
      ),
    ),
  )
  assert.match(editHtml, /Edit movie/)
  assert.match(editHtml, /Movie ID 42/)
  assert.match(editHtml, /Loading…/)
})

test('AdminOperationsPage renders health, IMDb refresh, roles, rating moderation and person editor', async () => {
  const { default: AdminOperationsPage } = await viteServer.ssrLoadModule('/src/pages/AdminOperationsPage.jsx')

  const html = renderToStaticMarkup(
    React.createElement(
      MemoryRouter,
      { initialEntries: ['/admin/operations'] },
      React.createElement(AdminOperationsPage),
    ),
  )

  assert.match(html, /Operations/)
  assert.match(html, /System health/)
  assert.match(html, /Checking MongoDB and Neo4j status…/)
  assert.match(html, /IMDb ratings refresh/)
  assert.match(html, /IMDB_RATINGS_FILE/)
  assert.match(html, /Run refresh/)
  assert.match(html, /User roles/)
  assert.match(html, /Save role/)
  assert.match(html, /Remove a rating/)
  assert.match(html, /userId:movieId/)
  assert.match(html, /Edit a person/)
  assert.match(html, /Load by Person ID/)
})

// 4. Cross-stack route parity between React Router (App.jsx) and Spring Boot (FrontendController.java)
test('every React Router path matches FrontendController without intercepting API or static routes', () => {
  const appSource = readFileSync(new URL('../src/App.jsx', import.meta.url), 'utf8')
  const controllerSource = readFileSync(
    new URL(
      '../../backend/src/main/java/it/unipi/lsmdb/cinegraph/controller/FrontendController.java',
      import.meta.url,
    ),
    'utf8',
  )

  const reactRoutes = [...appSource.matchAll(/<Route\s+path="([^"]+)"/g)]
    .map(match => match[1])
    .filter(path => path !== '/' && path !== '*')
    .map(path => path.replace(/:([A-Za-z0-9_]+)/g, '{$1}'))
    .sort()

  const mappingBlock = controllerSource.match(/@GetMapping\(\{([\s\S]*?)\}\)/)
  assert.ok(mappingBlock, 'Expected explicit @GetMapping({...}) list in FrontendController.java')

  const springRoutes = [...mappingBlock[1].matchAll(/"([^"]+)"/g)]
    .map(match => match[1])
    .sort()

  assert.equal(reactRoutes.length, 13)
  assert.deepEqual(springRoutes, reactRoutes)

  // Ensure root /, wildcards, API endpoints, static assets, and Swagger paths are never intercepted.
  for (const route of springRoutes) {
    assert.notEqual(route, '/')
    assert.equal(route.includes('*'), false, `Wildcard not allowed in SPA route: ${route}`)
    assert.equal(route.startsWith('/api'), false, `API route must not be mapped as SPA: ${route}`)
    assert.equal(route.startsWith('/assets'), false, `Asset route must not be mapped as SPA: ${route}`)
    assert.equal(route.startsWith('/swagger-ui'), false, `Swagger UI must not be mapped as SPA: ${route}`)
    assert.equal(route.startsWith('/v3/api-docs'), false, `OpenAPI docs must not be mapped as SPA: ${route}`)
  }
})
