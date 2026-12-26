import { request, query } from './client'
const base = '/users/me'
export const authenticate = (mode, body) => request('/auth/' + mode,{method:'POST',body,token:null})
export const me = () => request(base)
export const editAccount = body => request(base,{method:'PUT',body})
export const deleteAccount = () => request(base,{method:'DELETE'})
export const ratings = filters => request(base+'/ratings?'+query(filters))
export const ownRating = id => request(base+'/ratings/'+encodeURIComponent(id))
export const rate = (id,rating) => request(base+'/ratings/'+encodeURIComponent(id),{method:'PUT',body:{rating}})
export const removeRating = id => request(base+'/ratings/'+encodeURIComponent(id),{method:'DELETE'})
export const watchlist = filters => request(base+'/watchlist?'+query(filters))
export const watch = (id,add) => request(base+'/watchlist/'+encodeURIComponent(id),{method:add?'POST':'DELETE'})
export const recommendations = () => request(base+'/recommendations')
