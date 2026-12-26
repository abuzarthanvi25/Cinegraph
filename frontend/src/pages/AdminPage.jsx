import {useState} from 'react'
import {Link,useParams,useNavigate} from 'react-router-dom'
import * as admin from '../api/admin'
import {movie,movies,person} from '../api/catalogue'
import {useLoad,Status,PageHeader,DataTable,Pager,message,fmt} from '../components/Shared'
export function AdminPage(){
  const [q,setQ]=useState(''),[draft,setDraft]=useState(''),[page,setPage]=useState(0),[note,setNote]=useState('')
  const list=useLoad(()=>movies({q,page,size:20}),[q,page])
  async function remove(id){if(!confirm('Delete this movie and its ratings and watchlist links?'))return;try{setNote(message(await admin.deleteMovie(id)));list.reload()}catch(e){setNote(e.message)}}
  return <><PageHeader title="Manage catalogue" description="MongoDB source of truth; graph writes are synchronized through the outbox." action={<Link className="button" to="/admin/movies/new">+ New movie</Link>}/><div className="filters"><Link to="/admin/operations" className="button secondary">Operations</Link><form className="inline grow" onSubmit={e=>{e.preventDefault();setPage(0);setQ(draft)}}><input placeholder="Search catalogue" value={draft} onChange={e=>setDraft(e.target.value)}/><button>Search</button></form></div>{note&&<p className="notice">{note}</p>}
  <section className="panel"><Status state={list}>{rows=><><DataTable rows={rows} columns={[[ 'id','ID'],['title','Title',(v,r)=><Link to={'/movies/'+r.id}>{v}</Link>],['releaseYear','Year'],['ratingStats','Ratings',v=>fmt(v.count)],['id','Actions',id=><div className="actions"><Link to={'/admin/movies/'+id}>Edit</Link><button className="quiet danger-text" onClick={()=>remove(id)}>Delete</button></div>]]}/><Pager page={page} setPage={setPage} length={rows.length}/></>}</Status></section></>
}
function MovieForm({initial,id}){
  const navigate=useNavigate()
  const [title,setTitle]=useState(initial.title??''),[year,setYear]=useState(initial.releaseYear??''),[runtime,setRuntime]=useState(initial.runtimeMinutes??''),[genres,setGenres]=useState(initial.genres?.join(', ')??''),[imdbId,setImdbId]=useState(initial.imdbId??''),[imdbRating,setImdbRating]=useState(initial.imdbRating??''),[imdbVotes,setImdbVotes]=useState(initial.imdbVotes??''),[roles,setRoles]=useState(initial.movieRoles?.map(r=>r.personId+','+r.roleType).join('\n')??''),[note,setNote]=useState(''),[busy,setBusy]=useState(false)
  const numeric=v=>v===''?null:Number(v)
  async function save(e){e.preventDefault();setBusy(true);try{
    const movieRoles=roles.split('\n').filter(l=>l.trim()).map(line=>{const [personId,roleType]=line.split(',').map(s=>s.trim());return{personId,roleType}})
    const result=await admin.saveMovie(id,{title,releaseYear:numeric(year),runtimeMinutes:numeric(runtime),genres:genres.split(',').map(g=>g.trim()).filter(Boolean),imdbId:imdbId||null,imdbRating:numeric(imdbRating),imdbVotes:numeric(imdbVotes),movieRoles})
    setNote(message(result));if(!id)navigate('/admin/movies/'+result.movie.id)
  }catch(e){setNote(e.message)}finally{setBusy(false)}}
  return <form className="panel form-grid" onSubmit={save}><label className="full">Title<input required value={title} onChange={e=>setTitle(e.target.value)}/></label><label>Release year<input type="number" value={year} onChange={e=>setYear(e.target.value)}/></label><label>Runtime (minutes)<input type="number" value={runtime} onChange={e=>setRuntime(e.target.value)}/></label><label className="full">Genres (comma-separated)<input value={genres} onChange={e=>setGenres(e.target.value)}/></label><label>IMDb ID<input value={imdbId} onChange={e=>setImdbId(e.target.value)}/></label><label>IMDb rating / 10<input type="number" step=".1" value={imdbRating} onChange={e=>setImdbRating(e.target.value)}/></label><label>IMDb votes<input type="number" value={imdbVotes} onChange={e=>setImdbVotes(e.target.value)}/></label><label className="full">Principal roles (person ID, ACTOR or DIRECTOR, one per line)<textarea rows="6" value={roles} onChange={e=>setRoles(e.target.value)} placeholder="nm0000001,ACTOR"/></label><div className="actions full"><button disabled={busy}>Save movie</button><Link to="/admin" className="button secondary">Back</Link></div>{note&&<p className="notice full">{note}</p>}</form>
}
export function AdminMoviePage(){
  const {id}=useParams(),existing=id&&id!=='new'
  const state=useLoad(()=>existing?movie(id):Promise.resolve({}),[id])
  return <><PageHeader title={existing?'Edit movie':'New movie'}/><Status state={state}>{data=><MovieForm key={id} initial={data} id={existing?id:null}/>}</Status></>
}
export function OperationsPage(){
  const h=useLoad(admin.health,[])
  const [uid,setUid]=useState(''),[role,setRole]=useState('ANALYST'),[ratingId,setRatingId]=useState(''),[pid,setPid]=useState(''),[record,setRecord]=useState(null),[note,setNote]=useState(''),[busy,setBusy]=useState(false)
  async function task(fn){setBusy(true);try{const result=await fn();setNote(result?.modifiedMovies!==undefined?'IMDb rows processed: '+fmt(result.sourceRows)+', movies updated: '+fmt(result.modifiedMovies):message(result));h.reload()}catch(e){setNote(e.message)}finally{setBusy(false)}}
  async function findPerson(e){e.preventDefault();try{setRecord(await person(pid));setNote('')}catch(e){setNote(e.message);setRecord(null)}}
  return <><PageHeader title="Operations" action={<Link className="button secondary" to="/admin">Catalogue maintenance</Link>}/>
  <section className="panel"><div className="section-title"><h2>Database health</h2><button className="secondary" onClick={h.reload}>Refresh</button></div><Status state={h}>{v=><div className="health-grid"><div><small>MongoDB replica set</small><strong className={v.mongo?'good':'danger-text'}>{v.mongo?'Online':'Offline'}</strong><p>Primary: {v.primary??'Unknown'}</p><p>{v.members?.join(' · ')}</p></div><div><small>Neo4j</small><strong className={v.neo4j?'good':'danger-text'}>{v.neo4j?'Online':'Offline'}</strong></div><div><small>Pending graph writes</small><strong>{fmt(v.pendingSync)}</strong></div></div>}</Status></section>
  {note&&<p className="notice" role="status">{note}</p>}
  <div className="ops-grid"><section className="panel"><h2>Change user role</h2><form onSubmit={e=>{e.preventDefault();task(()=>admin.role(uid,role))}}><label>User ID<input required value={uid} onChange={e=>setUid(e.target.value)}/></label><label>Role<select value={role} onChange={e=>setRole(e.target.value)}><option>USER</option><option>ANALYST</option></select></label><button disabled={busy}>Update role</button></form></section>
  <section className="panel"><h2>Rating moderation</h2><form onSubmit={e=>{e.preventDefault();if(confirm('Remove this rating?'))task(()=>admin.removeRating(ratingId))}}><label>Rating ID<input required value={ratingId} onChange={e=>setRatingId(e.target.value)} placeholder="userId:movieId"/></label><button disabled={busy} className="danger">Remove rating</button></form></section>
  <section className="panel"><h2>Refresh IMDb</h2><p className="muted">Process the title.ratings file configured on the server.</p><button disabled={busy} onClick={()=>task(admin.ingest)}>Refresh IMDb ratings</button></section>
  <section className="panel"><h2>Edit person</h2><form onSubmit={findPerson}><label>Person ID<input required value={pid} onChange={e=>setPid(e.target.value)}/></label><button>Find person</button></form>{record&&<form onSubmit={e=>{e.preventDefault();task(()=>admin.editPerson(record.id,{name:record.name,birthYear:record.birthYear===''?null:record.birthYear,deathYear:record.deathYear===''?null:record.deathYear}))}}><label>Name<input value={record.name} onChange={e=>setRecord({...record,name:e.target.value})}/></label><label>Birth year<input type="number" value={record.birthYear??''} onChange={e=>setRecord({...record,birthYear:e.target.value===''?null:Number(e.target.value)})}/></label><label>Death year<input type="number" value={record.deathYear??''} onChange={e=>setRecord({...record,deathYear:e.target.value===''?null:Number(e.target.value)})}/></label><button disabled={busy}>Save person</button></form>}</section></div></>
}
