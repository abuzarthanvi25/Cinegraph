import {BrowserRouter,Routes,Route,NavLink,Link,Navigate} from 'react-router-dom'
import {AuthProvider,useAuth} from './context/AuthContext'
import HomePage from './pages/HomePage'
import MoviePage from './pages/MoviePage'
import {PeoplePage,PersonPage} from './pages/PeoplePage'
import AuthPage from './pages/AuthPage'
import ForYouPage from './pages/ForYouPage'
import AccountPage from './pages/AccountPage'
import {InsightsPage,TalentPage} from './pages/InsightsPage'
import {AdminPage,AdminMoviePage,OperationsPage} from './pages/AdminPage'
function Guard({roles,children}){
  const {account,checking}=useAuth()
  if(checking)return <p className="notice">Checking session…</p>
  if(!account)return <Navigate to="/login" replace/>
  if(roles&&!roles.includes(account.role))return <div className="notice error">You do not have permission to access this page.</div>
  return children
}
function Layout(){
  const {account,logout}=useAuth()
  const analyst=account&&['ANALYST','ADMIN'].includes(account.role),admin=account?.role==='ADMIN'
  return <><header className="topbar"><Link className="brand" to="/"><span className="brand-mark">C</span>Cine<span>Graph</span></Link><nav>{account&&<NavLink to="/for-you">For you</NavLink>}<NavLink to="/" end>Catalogue</NavLink><NavLink to="/people">People</NavLink>{analyst&&<><NavLink to="/insights">Insights</NavLink><NavLink to="/talent">Talent</NavLink></>}{admin&&<NavLink to="/admin">Admin</NavLink>}</nav><div className="session">{account?<><Link to="/account">{account.username}<small>{account.role}</small></Link><button className="logout" onClick={logout}>Log out</button></>:<><Link to="/login">Log in</Link><Link className="button" to="/register">Register</Link></>}</div></header>
  <main><Routes><Route path="/" element={<HomePage/>}/><Route path="/movies/:id" element={<MoviePage/>}/><Route path="/people" element={<PeoplePage/>}/><Route path="/people/:id" element={<PersonPage/>}/><Route path="/login" element={<AuthPage key="login"/>}/><Route path="/register" element={<AuthPage key="register" register/>}/><Route path="/for-you" element={<Guard><ForYouPage/></Guard>}/><Route path="/account" element={<Guard><AccountPage/></Guard>}/><Route path="/insights" element={<Guard roles={['ANALYST','ADMIN']}><InsightsPage/></Guard>}/><Route path="/talent" element={<Guard roles={['ANALYST','ADMIN']}><TalentPage/></Guard>}/><Route path="/admin" element={<Guard roles={['ADMIN']}><AdminPage/></Guard>}/><Route path="/admin/movies/:id" element={<Guard roles={['ADMIN']}><AdminMoviePage/></Guard>}/><Route path="/admin/operations" element={<Guard roles={['ADMIN']}><OperationsPage/></Guard>}/><Route path="*" element={<p>Page not found. <Link to="/">Return to catalogue</Link></p>}/></Routes></main><footer>CineGraph · MovieLens + IMDb · University of Pisa</footer></>
}
export default function App(){return <BrowserRouter><AuthProvider><Layout/></AuthProvider></BrowserRouter>}
