import {useState} from 'react'
import {useNavigate} from 'react-router-dom'
import {editAccount,deleteAccount} from '../api/accounts'
import {useAuth} from '../context/AuthContext'
import {PageHeader} from '../components/Shared'
export default function AccountPage(){
  const {account,setAccount,logout}=useAuth(),navigate=useNavigate()
  const [username,setUsername]=useState(account.username),[currentPassword,setCurrent]=useState(''),[password,setPassword]=useState(''),[note,setNote]=useState('')
  async function save(e){e.preventDefault();try{setAccount(await editAccount({username,currentPassword,password}));setNote('Account updated.');setCurrent('');setPassword('')}catch(e){setNote(e.message)}}
  async function remove(){if(!confirm('Delete your account and all ratings and watchlist entries?'))return;try{await deleteAccount();logout();navigate('/')}catch(e){setNote(e.message)}}
  return <><PageHeader title="My account" description={account.role+' · '+account.id}/><div className="panel narrow"><form onSubmit={save}><label>Username<input value={username} onChange={e=>setUsername(e.target.value)} required/></label><label>Current password<input type="password" value={currentPassword} onChange={e=>setCurrent(e.target.value)} required/></label><label>New password (optional)<input type="password" value={password} onChange={e=>setPassword(e.target.value)}/></label><button>Save changes</button></form>{note&&<p className="notice">{note}</p>}<hr/>{account.role!=='ADMIN'&&<button className="danger" onClick={remove}>Delete account</button>}<button className="secondary" onClick={()=>{logout();navigate('/')}}>Log out</button></div></>
}
