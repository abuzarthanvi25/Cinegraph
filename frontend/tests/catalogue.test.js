import { afterEach, beforeEach, test } from 'node:test'
import assert from 'node:assert/strict'
import { getMovies, getPeople, getPerson } from '../src/api/catalogue.js'
import { initials, lifespan, toPage } from '../src/components/format.js'

const original = globalThis.fetch
let urls

beforeEach(() => {
  urls = []
  Object.defineProperty(globalThis, 'sessionStorage', { configurable: true, value: {
    getItem: () => null, setItem: () => {}, removeItem: () => {},
  } })
  globalThis.fetch = async url => {
    urls.push(url)
    return new Response('[]')
  }
})
afterEach(() => { globalThis.fetch = original })

test('movie filters become query parameters and empty ones are dropped', async () => {
  await getMovies({ q: 'toy story', genre: '', yearFrom: '1990', minRatings: '', sort: 'popular', page: 0, size: 20 })
  assert.equal(urls[0], '/api/movies?q=toy+story&yearFrom=1990&sort=popular&page=0&size=20')
})

test('people search and person ids are encoded', async () => {
  await getPeople({ q: 'tom hanks', page: 1, size: 20 })
  await getPerson('nm/1')
  assert.deepEqual(urls, ['/api/people?q=tom+hanks&page=1&size=20', '/api/people/nm%2F1'])
})

test('initials ignore the MovieLens year suffix and punctuation', () => {
  assert.equal(initials('Toy Story (1995)'), 'TS')
  assert.equal(initials('Matrix, The (1999)'), 'MT')
  assert.equal(initials('Heat (1995)'), 'H')
  assert.equal(initials(''), '')
})

test('lifespan and page parsing', () => {
  assert.equal(lifespan({ birthYear: 1940, deathYear: 2011 }), '1940–2011')
  assert.equal(lifespan({ birthYear: 1968, deathYear: null }), 'b. 1968')
  assert.equal(lifespan({ birthYear: null, deathYear: null }), '')
  assert.equal(toPage('3'), 3)
  assert.equal(toPage('-1'), 0)
  assert.equal(toPage('abc'), 0)
  assert.equal(toPage(null), 0)
})
