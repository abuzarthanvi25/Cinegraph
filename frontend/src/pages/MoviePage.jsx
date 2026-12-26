import {useState} from 'react'
import {Link,useParams} from 'react-router-dom'
import {movie,alsoLiked} from '../api/catalogue'
import {ownRating,rate,removeRating,watch} from '../api/accounts'
import {useAuth} from '../context/AuthContext'
import {useLoad,Status,Poster,MovieGrid,fmt,message} from '../components/Shared'
export default function MoviePage(){
  const {id}=useParams(),{account}=useAuth()
  const [score,setScore]=useState(4),[note,setNote]=useState(''),[busy,setBusy]=useState(false),[showAll,setShowAll]=useState(false)
  const details=useLoad(()=>movie(id),[id])
  const similar=useLoad(()=>alsoLiked(id),[id])
  const myRating=useLoad(()=>account?ownRating(id):Promise.resolve(null),[id,account?.id])
  async function action(fn){setBusy(true);setNote('');try{const r=await fn();setNote(message(r));details.reload();myRating.reload();similar.reload()}catch(e){setNote(e.message)}finally{setBusy(false)}}
  return <><Link className="back" to="/">← Catalogue</Link><Status state={details}>{m=><><section className="movie-detail panel"><Poster title={m.title} large/><div><p className="muted">{m.genres.join(' · ')}</p><h1>{m.title}</h1><p>{m.releaseYear??'Unknown year'} · {m.runtimeMinutes?m.runtimeMinutes+' min':'Runtime unavailable'}</p><div className="stat-row"><div><small>MovieLens average / 5</small><strong>★ {fmt(m.ratingStats.avg)}</strong><span>{fmt(m.ratingStats.count)} ratings</span></div><div><small>IMDb score / 10</small><strong>{fmt(m.imdbRating)}</strong><span>{fmt(m.imdbVotes)} votes</span></div></div>
  {account?<div className="actions"><label>My rating<select value={score} onChange={e=>setScore(Number(e.target.value))}>{Array.from({length:10},(_,i)=>(i+1)/2).map(v=><option key={v}>{v}</option>)}</select></label><button disabled={busy} onClick={()=>action(()=>rate(id,score))}>Save rating</button><button className="secondary" disabled={busy} onClick={()=>action(()=>removeRating(id))}>Remove rating</button><button className="secondary" disabled={busy} onClick={()=>action(()=>watch(id,true))}>+ Watchlist</button><button className="quiet" disabled={busy} onClick={()=>action(()=>watch(id,false))}>Remove from list</button><p className="muted">Current rating: {myRating.data?.rating??'Not rated'}</p></div>:<Link className="button" to="/login">Log in to rate or save</Link>}
  {note&&<p role="status" className="notice">{note}</p>}</div></section>
  <section className="panel"><h2>Cast and directors</h2><div className="credit-grid">{(showAll?m.movieRoles:m.movieRoles.slice(0,10)).map(r=><Link className="credit" to={'/people/'+r.personId} key={r.personId+r.roleType}><span>{r.name}</span><small>{r.roleType}</small></Link>)}</div>{!m.movieRoles.length&&<p className="muted">No principal credits available.</p>}{m.movieRoles.length>10&&<button className="quiet" onClick={()=>setShowAll(v=>!v)}>{showAll?'Show less':'Show all credits'}</button>}</section></>}</Status>
  <section className="section"><h2>Viewers also liked</h2><p className="muted">Neo4j · shared ratings of four stars or higher.</p><Status state={similar} empty="Not enough shared high ratings yet.">{rows=><MovieGrid movies={rows}/>}</Status></section></>
}
