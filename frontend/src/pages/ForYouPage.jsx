import {useState} from 'react'
import {Link} from 'react-router-dom'
import {watchlist,recommendations,ratings,watch,removeRating} from '../api/accounts'
import {movies} from '../api/catalogue'
import {useLoad,Status,PageHeader,MovieGrid,Pager,DataTable} from '../components/Shared'
export default function ForYouPage(){
  const [wp,setWp]=useState(0),[rp,setRp]=useState(0),[note,setNote]=useState('')
  const rec=useLoad(recommendations,[]),popular=useLoad(()=>movies({sort:'popular',size:8}),[])
  const saved=useLoad(()=>watchlist({page:wp,size:20}),[wp]),rated=useLoad(()=>ratings({page:rp,size:20}),[rp])
  async function change(f){try{await f();saved.reload();rated.reload();rec.reload();setNote('Updated.')}catch(e){setNote(e.message)}}
  return <><PageHeader title="For you" description="Recommendations based on your saved and highly rated films." action={<Link className="button secondary" to="/account">My account</Link>}/>
  {note&&<p className="notice">{note}</p>}
  <section className="section"><h2>Recommended movies</h2>{!rec.loading&&!rec.error&&rec.data?.length===0?<><p className="muted">No graph matches yet. Start with popular movies.</p><Status state={popular}>{rows=><MovieGrid movies={rows}/>}</Status></>:<Status state={rec}>{rows=><MovieGrid movies={rows}/>}</Status>}</section>
  <section className="panel"><h2>Watchlist</h2><Status state={saved} empty="Your watchlist is empty.">{rows=><><DataTable rows={rows} columns={[[ 'title','Movie',(v,r)=><Link to={'/movies/'+r.id}>{v}</Link>],['id','Action',v=><button className="quiet" onClick={()=>change(()=>watch(v,false))}>Remove</button>]]}/><Pager page={wp} setPage={setWp} length={rows.length}/></>}</Status></section>
  <section className="panel"><h2>My ratings</h2><Status state={rated} empty="No ratings yet.">{rows=><><DataTable rows={rows} columns={[[ 'title','Movie',(v,r)=><Link to={'/movies/'+r.movieId}>{v}</Link>],['rating','Rating / 5'],['ratedAt','Date',v=>new Date(v).toLocaleDateString()],['movieId','Action',v=><button className="quiet" onClick={()=>change(()=>removeRating(v))}>Remove</button>]]}/><Pager page={rp} setPage={setRp} length={rows.length}/></>}</Status></section></>
}
