import { request, query } from './client.js'

export const getMovies = (filters = {}) => request(`/movies?${query(filters)}`)
export const getMovie = id => request(`/movies/${encodeURIComponent(id)}`)
export const getPeople = (filters = {}) => request(`/people?${query(filters)}`)
export const getPerson = id => request(`/people/${encodeURIComponent(id)}`)
export const getAlsoLiked = (id, limit = 5) => request(`/movies/${encodeURIComponent(id)}/also-liked?${query({ limit })}`)
