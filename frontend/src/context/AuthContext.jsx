/* Shared helpers intentionally colocated with the components. */
/* eslint-disable react-refresh/only-export-components */
import {createContext,useState,useEffect,useContext} from 'react'
import {authenticate,me} from '../api/accounts'

const AuthContext=createContext(null)
export function AuthProvider({children}) {
  const [account,setAccount]=useState(null)
  const [checking,setChecking]=useState(!!sessionStorage.getItem('cinegraph.token'))
  useEffect(()=>{
    let active=true
    if(sessionStorage.getItem('cinegraph.token')) me().then(a=>{if(active)setAccount(a)}).catch(()=>sessionStorage.removeItem('cinegraph.token')).finally(()=>{if(active)setChecking(false)})
    return ()=>{active=false}
  },[])
  async function login(mode,credentials) {
    const result=await authenticate(mode,credentials)
    sessionStorage.setItem('cinegraph.token',result.token)
    setAccount(result.account)
    return result
  }
  function logout(){sessionStorage.removeItem('cinegraph.token');setAccount(null)}
  return <AuthContext.Provider value={{account,checking,login,logout,setAccount}}>{children}</AuthContext.Provider>
}
export function useAuth(){return useContext(AuthContext)}
