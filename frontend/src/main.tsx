import React,{useCallback,useEffect,useRef,useState} from 'react';
import{createRoot}from'react-dom/client';
import '@fontsource-variable/inter';
import '@fontsource/space-grotesk/latin-600.css';
import '@fontsource/space-grotesk/latin-700.css';
import './style.css';
import{api,ApiError,friendly,loadSession,type Session}from'./api';
import{ConfirmDialog,Modal,Toasts,Wisps,type Confirm,type Toast}from'./ui';
import{AuthFlow}from'./auth';
import{UserApp}from'./user';
import{AdminApp}from'./admin';
import{AppContext,type AppCtx,type Run}from'./context';

function ReauthDialog({open,onDone,onCancel,mfaRequired}:{mfaRequired:boolean;open:boolean;onDone:()=>void;onCancel:()=>void}){
 const[password,setPassword]=useState('');const[code,setCode]=useState('');const[error,setError]=useState('');const[busy,setBusy]=useState(false);
 useEffect(()=>{if(!open){setPassword('');setCode('');setError('')}},[open]);
 return <Modal open={open} onClose={onCancel} labelledBy="reauth-title">
  <h2 id="reauth-title">Confirm it’s you</h2>
  <p className="sub">This action needs your password{mfaRequired?' and a fresh authenticator code':''}. beam will carry on once you’ve confirmed.</p>
  {error&&<div className="callout bad" role="alert">{error}</div>}
  <form className="form" onSubmit={async e=>{e.preventDefault();setBusy(true);setError('');
   try{await api('/auth/reauthenticate','POST',{password,code});await loadSession();onDone()}catch(err){setError(friendly(err))}finally{setBusy(false)}}}>
   <label className="field">Current password<input className="input" type="password" autoComplete="current-password" required value={password} onChange={e=>setPassword(e.target.value)}/></label>
   {mfaRequired&&<label className="field">Authenticator code<input className="input code" inputMode="numeric" autoComplete="one-time-code" pattern="[0-9]{6}" maxLength={6} required value={code} onChange={e=>setCode(e.target.value.replace(/\D/g,''))}/></label>}
   <div className="row end"><button type="button" className="btn" onClick={onCancel}>Cancel</button><button className="btn primary" disabled={busy}>Confirm</button></div>
  </form>
 </Modal>;
}

function App(){
 const[session,setSession]=useState<Session>({stage:'LOADING',authenticated:false});
 const[busy,setBusy]=useState(false);
 const[toasts,setToasts]=useState<Toast[]>([]);
 const[confirm,setConfirm]=useState<Confirm|null>(null);
 const[reauthOpen,setReauthOpen]=useState(false);
 const pending=useRef<{fn:()=>Promise<void>;success?:string;resolve:(ok:boolean)=>void}|null>(null);
 const seq=useRef(0);
 const[version,setVersion]=useState(0);

 const toast=useCallback((text:string,kind:'ok'|'error'='ok')=>{
  const id=++seq.current;setToasts(t=>[...t.slice(-3),{id,text,kind}]);
  window.setTimeout(()=>setToasts(t=>t.filter(x=>x.id!==id)),kind==='error'?9000:4500);
 },[]);
 const reload=useCallback(async()=>{
  try{setSession(await loadSession());setVersion(v=>v+1)}catch(e){toast(friendly(e),'error')}
 },[toast]);
 useEffect(()=>{void reload()},[reload]);

 const run:Run=useCallback(async(fn,success)=>{
  setBusy(true);
  try{await fn();if(success)toast(success);await reload();return true}
  catch(e){
   if(e instanceof ApiError&&e.code==='REAUTHENTICATION_REQUIRED'){
    return new Promise<boolean>(resolve=>{pending.current={fn,success,resolve};setReauthOpen(true)});
   }
   toast(friendly(e),'error');
   if(e instanceof ApiError&&['SESSION_EXPIRED','AUTHENTICATION_REQUIRED'].includes(e.code))await reload();
   return false;
  }finally{setBusy(false)}
 },[reload,toast]);

 const signOut=()=>void run(async()=>{await api('/auth/logout','POST');window.location.hash=''});
 const ctx:AppCtx={session,busy,version,run,toast,ask:setConfirm,reload,signOut};
 const insecure=session.security?.insecureHttp||window.location.protocol==='http:';

 return <AppContext.Provider value={ctx}>
  <div className="shell">
   {insecure&&<aside className="insecure-banner" role="alert"><strong>Insecure HTTP mode</strong><br/>Passwords, session cookies and API keys travel unencrypted over the network. Use only on a trusted network.</aside>}
   {session.stage==='LOADING'?<div className="loading" role="status" aria-label="Loading"><span className="pulse"/></div>:
    !session.authenticated?<><Wisps full/><AuthFlow/></>:
    <><Wisps/>{session.account?.role==='ADMIN'?<AdminApp/>:<UserApp/>}</>}
  </div>
  <ConfirmDialog confirm={confirm} busy={busy} onClose={()=>setConfirm(null)}/>
  <ReauthDialog open={reauthOpen} mfaRequired={session.account?.mfaRequired??false}
   onCancel={()=>{setReauthOpen(false);pending.current?.resolve(false);pending.current=null}}
   onDone={async()=>{setReauthOpen(false);const p=pending.current;pending.current=null;if(p)p.resolve(await run(p.fn,p.success))}}/>
  <Toasts toasts={toasts} dismiss={id=>setToasts(t=>t.filter(x=>x.id!==id))}/>
 </AppContext.Provider>;
}

createRoot(document.getElementById('root')!).render(<App/>);
