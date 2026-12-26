import { request, query } from './client'
export const movies = filters => request('/movies?' + query(filters))
export const movie = id => request('/movies/' + encodeURIComponent(id))
export const people = filters => request('/people?' + query(filters))
export const person = id => request('/people/' + encodeURIComponent(id))
export const alsoLiked = id => request('/movies/' + encodeURIComponent(id) + '/also-liked')
