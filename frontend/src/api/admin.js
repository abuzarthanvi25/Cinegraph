import { request } from './client.js'

const BASE = '/admin'

// Reports MongoDB replica-set health, Neo4j reachability, and pending outbox/cascade counts.
export function getAdminHealth(options = {}) {
  return request(`${BASE}/health`, { ...options, method: 'GET' })
}

// Creates a new movie in MongoDB and queues a MOVIE graph sync event.
export function createMovie(input, options = {}) {
  return request(`${BASE}/movies`, { ...options, method: 'POST', body: input })
}

// Updates an existing movie; rated-movie title/genre edits trigger durable batched cascades.
export function updateMovie(id, input, options = {}) {
  return request(`${BASE}/movies/${encodeURIComponent(id)}`, {
    ...options,
    method: 'PUT',
    body: input,
  })
}

// Deletes a movie in MongoDB, queues Neo4j removal, and drains ratings in bounded batches.
export function deleteMovie(id, options = {}) {
  return request(`${BASE}/movies/${encodeURIComponent(id)}`, {
    ...options,
    method: 'DELETE',
  })
}

// Updates a person's metadata; credited-person renames trigger durable batched cascades.
export function editPerson(id, input, options = {}) {
  return request(`${BASE}/people/${encodeURIComponent(id)}`, {
    ...options,
    method: 'PUT',
    body: input,
  })
}

// Changes an active non-admin account's role between USER and ANALYST.
export function updateUserRole(id, role, options = {}) {
  return request(`${BASE}/users/${encodeURIComponent(id)}/role`, {
    ...options,
    method: 'PUT',
    body: { role },
  })
}

// Moderates (removes) a rating by its composite ID (<userId>:<movieId>).
export function removeRating(id, options = {}) {
  return request(`${BASE}/ratings/${encodeURIComponent(id)}`, {
    ...options,
    method: 'DELETE',
  })
}

// Runs the server-configured IMDb title.ratings refresh job.
export function refreshImdb(options = {}) {
  return request(`${BASE}/ingestions`, { ...options, method: 'POST' })
}
