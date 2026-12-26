import {useState} from 'react'
import {Link,useParams} from 'react-router-dom'
import {people,person,movies} from '../api/catalogue'
import {useLoad,Status,PageHeader,Pager,MovieGrid} from '../components/Shared'
export function PeoplePage(){
  const [draft,setDraft]=useState(''),[q,setQ]=useState(''),[page,setPage]=useState(0)
  const list=useLoad(()=>people({q,page,size:20}),[q,page])
  return <><PageHeader title="People" description="Explore the actors and directors in the catalogue."/><form className="filters" onSubmit={e=>{e.preventDefault();setPage(0);setQ(draft)}}><label className="grow">Name<input value={draft} onChange={e=>setDraft(e.target.value)} placeholder="Search people…"/></label><button>Search</button></form>
  <Status state={list}>{rows=><><div className="people-grid">{rows.map(p=><Link className="panel person-card" key={p.id} to={'/people/'+p.id}><div className="avatar">{p.name[0]}</div><div><strong>{p.name}</strong><p className="muted">{p.birthYear??'Birth year unknown'}{p.deathYear?'–'+p.deathYear:''}</p></div></Link>)}</div><Pager page={page} setPage={setPage} length={rows.length}/></>}</Status></>
}
export function PersonPage(){
  const {id}=useParams(),[page,setPage]=useState(0)
  const data=useLoad(()=>person(id),[id]),films=useLoad(()=>movies({personId:id,page,size:20}),[id,page])
  return <><Link className="back" to="/people">← People</Link><Status state={data}>{p=><section className="panel"><PageHeader title={p.name} description={p.birthYear?String(p.birthYear)+(p.deathYear?'–'+p.deathYear:''):''}/><h2>Known for</h2><div className="credit-grid">{p.knownFor.map(k=><Link className="credit" key={k.movieId} to={'/movies/'+k.movieId}>{k.title}</Link>)}</div></section>}</Status><h2>Catalogue credits</h2><Status state={films}>{rows=><><MovieGrid movies={rows}/><Pager page={page} setPage={setPage} length={rows.length}/></>}</Status></>
}
