import { request, query } from './client.js'

const base = '/users/me'
export const editAccount = body => request(base, { method: 'PUT', body })
export const deleteAccount = () => request(base, { method: 'DELETE' })
export const ratings = filters => request(base + '/ratings?' + query(filters))
export const ownRating = id => request(base + '/ratings/' + encodeURIComponent(id))
export const rate = (id, rating) => request(base + '/ratings/' + encodeURIComponent(id), {
  method: 'PUT', body: { rating },
})
export const removeRating = id => request(base + '/ratings/' + encodeURIComponent(id), { method: 'DELETE' })
export const watchStatus = id => request(base + '/watchlist/' + encodeURIComponent(id))
export const watch = id => request(base + '/watchlist/' + encodeURIComponent(id), { method: 'POST' })
export const unwatch = id => request(base + '/watchlist/' + encodeURIComponent(id), { method: 'DELETE' })
export const watchlist = filters => request(base + '/watchlist?' + query(filters))
export const recommendations = (limit = 8) => request(base + '/recommendations?' + query({ limit }))
