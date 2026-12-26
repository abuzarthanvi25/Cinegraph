/* Shared helpers intentionally colocated with the components. */
/* eslint-disable react-refresh/only-export-components */
import {useState} from 'react'
import {movies} from '../api/catalogue'
import {useLoad,Status,PageHeader,MovieGrid,Pager} from '../components/Shared'
export const genres=['Action','Adventure','Animation','Children','Comedy','Crime','Documentary','Drama','Fantasy','Film-Noir','Horror','IMAX','Musical','Mystery','Romance','Sci-Fi','Thriller','War','Western']
export default function HomePage(){
  const [draft,setDraft]=useState('')
  const [q,setQ]=useState('')
  const [genre,setGenre]=useState('')
  const [yearFrom,setYearFrom]=useState('')
  const [sort,setSort]=useState('popular')
  const [page,setPage]=useState(0)
  const result=useLoad(()=>movies({q,genre,yearFrom,sort,page,size:20}),[q,genre,yearFrom,sort,page])
  return <><PageHeader title="Movie catalogue" description="Explore the MovieLens catalogue enriched with IMDb principal cast and ratings."/>
  <form className="filters" onSubmit={e=>{e.preventDefault();setQ(draft);setPage(0)}}>
    <label className="grow">Search title<input value={draft} onChange={e=>setDraft(e.target.value)} placeholder="Search movies…"/></label>
    <label>Genre<select value={genre} onChange={e=>{setGenre(e.target.value);setPage(0)}}><option value="">All genres</option>{genres.map(g=><option key={g}>{g}</option>)}</select></label>
    <label>Released after<input type="number" min="1800" max="2100" value={yearFrom} onChange={e=>{setYearFrom(e.target.value);setPage(0)}} placeholder="Any year"/></label>
    <label>Sort<select value={sort} onChange={e=>{setSort(e.target.value);setPage(0)}}><option value="popular">Most rated</option><option value="rating">Highest rated</option><option value="year">Newest</option><option value="title">Title</option></select></label><button>Search</button>
  </form>
  <Status state={result}>{data=><><MovieGrid movies={data}/><Pager page={page} setPage={setPage} length={data.length}/></>}</Status>
  </>}
