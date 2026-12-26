import {useState} from 'react'
import {Link,useNavigate} from 'react-router-dom'
import {useAuth} from '../context/AuthContext'
export default function AuthPage({register=false}){
  const [username,setUsername]=useState(''),[password,setPassword]=useState(''),[error,setError]=useState(''),[busy,setBusy]=useState(false)
  const {login}=useAuth(),navigate=useNavigate()
  async function submit(e){e.preventDefault();setBusy(true);setError('');try{await login(register?'register':'login',{username,password});navigate('/for-you')}catch(e){setError(e.message)}finally{setBusy(false)}}
  return <section className="auth-card panel"><h1>{register?'Create account':'Welcome back'}</h1><p className="muted">Save movies, rate your favourites and explore recommendations.</p><form onSubmit={submit}><label>Username<input autoComplete="username" required value={username} onChange={e=>setUsername(e.target.value)}/></label><label>Password<input type="password" autoComplete={register?'new-password':'current-password'} minLength={register?8:undefined} required value={password} onChange={e=>setPassword(e.target.value)}/></label>{error&&<p className="notice error">{error}</p>}<button disabled={busy}>{busy?'Please wait…':register?'Register':'Log in'}</button></form><p>{register?<Link to="/login">Already have an account? Log in</Link>:<Link to="/register">New to CineGraph? Register</Link>}</p></section>
}
