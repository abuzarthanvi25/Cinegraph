import { request, query } from './client'
export const insight = (name, filters) => request('/insights/'+name+'?'+query(filters))
export const casting = (id,filters) => request('/insights/casting/'+encodeURIComponent(id)+'?'+query(filters))
