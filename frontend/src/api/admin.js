import {request} from './client'
const base='/admin'
export const health=()=>request(base+'/health')
export const saveMovie=(id,body)=>request(base+'/movies'+(id?'/'+encodeURIComponent(id):''),{method:id?'PUT':'POST',body})
export const deleteMovie=id=>request(base+'/movies/'+encodeURIComponent(id),{method:'DELETE'})
export const editPerson=(id,body)=>request(base+'/people/'+encodeURIComponent(id),{method:'PUT',body})
export const role=(id,role)=>request(base+'/users/'+encodeURIComponent(id)+'/role',{method:'PUT',body:{role}})
export const removeRating=id=>request(base+'/ratings/'+encodeURIComponent(id),{method:'DELETE'})
export const ingest=()=>request(base+'/ingestions',{method:'POST'})
