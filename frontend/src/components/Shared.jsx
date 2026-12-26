/* Shared helpers intentionally colocated with the components. */
/* eslint-disable react-refresh/only-export-components */
import {useEffect,useState} from 'react'
import {Link} from 'react-router-dom'

export function useLoad(loader,dependencies) {
  const [state,setState]=useState({data:null,error:'',loading:true})
  const [version,setVersion]=useState(0)
  useEffect(()=>{
    let active=true
    Promise.resolve().then(()=>{if(active)setState({data:null,error:'',loading:true});return loader()})
      .then(data=>{if(active)setState({data,error:'',loading:false})})
      .catch(error=>{if(active)setState({data:null,error:error.message,loading:false})})
    return ()=>{active=false}
    // The caller supplies the explicit request parameters.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  },[...dependencies,version])
  return {...state,reload:()=>setVersion(v=>v+1)}
}
export function Status({state,children,empty='No results found.'}) {
  if(state.loading)return <p className="notice">Loading…</p>
  if(state.error)return <div className="notice error">{state.error} <button className="quiet" onClick={state.reload}>Retry</button></div>
  if(Array.isArray(state.data)&&!state.data.length)return <><p className="notice">{empty}</p>{children([])}</>
  return children(state.data)
}
export function PageHeader({title,description,action}) {return <div className="page-head"><div><h1>{title}</h1>{description&&<p>{description}</p>}</div>{action}</div>}
export function Poster({title='',large=false}) {
  const palette=['#253552','#655143','#394b46','#4d3d5d','#334e64']
  const seed=[...title].reduce((n,c)=>n+c.charCodeAt(0),0)
  return <div className={'poster'+(large?' large':'')} style={{background:palette[seed%palette.length]}}><span>{title.split(/[\s:]+/).filter(Boolean).slice(0,2).map(s=>s[0]?.toUpperCase()).join('')}</span><small>{title}</small></div>
}
export const fmt=n=>n===null||n===undefined?'—':Number(n).toLocaleString(undefined,{maximumFractionDigits:2})
export function MovieCard({m}) {return <Link className="movie-card" to={'/movies/'+m.id}><Poster title={m.title}/><div className="card-title">{m.title}</div><div className="muted">{m.releaseYear??''} {m.genres?.slice(0,2).join(' · ')}</div><div className="rating">★ {fmt(m.ratingStats?.avg)} <span className="muted">{m.ratingStats?fmt(m.ratingStats.count)+' ratings':m.score?fmt(m.score)+' shared viewers':''}</span></div></Link>}
export function MovieGrid({movies}){return <div className="movie-grid">{movies.map(m=><MovieCard key={m.id} m={m}/>)}</div>}
export function Pager({page,setPage,length,size=20}){return <div className="pager"><button className="secondary" disabled={page===0} onClick={()=>setPage(page-1)}>Previous</button><span>Page {page+1}</span><button className="secondary" disabled={length<size} onClick={()=>setPage(page+1)}>Next</button></div>}
export function DataTable({rows,columns}) {return <div className="table-scroll"><table><thead><tr>{columns.map(([key,label],i)=><th key={key+i}>{label}</th>)}</tr></thead><tbody>{rows.map((row,i)=><tr key={row.id??(row.genre??'')+'-'+(row.year??i)}>{columns.map(([key,,render],i)=><td key={key+i}>{render?render(row[key],row):typeof row[key]==='number'?fmt(row[key]):row[key]??'—'}</td>)}</tr>)}</tbody></table></div>}
export function message(result){return result?.graphPending?'Saved in MongoDB. Graph update pending; it will retry automatically.':'Saved successfully.'}
