import React,{useEffect,useRef,useState} from 'react';
import QRCode from'qrcode';
import{api}from'./api';
import{useApp}from'./context';
import{Wordmark}from'./ui';

function CodeInput({value,onChange,autoSubmit=true}:{value:string;onChange:(v:string)=>void;autoSubmit?:boolean}){
 const ref=useRef<HTMLInputElement>(null);
 useEffect(()=>{ref.current?.focus()},[]);
 return <label className="field">Six-digit code
  <input ref={ref} className="input code" inputMode="numeric" autoComplete="one-time-code" pattern="[0-9]{6}" maxLength={6} required placeholder="000000"
   value={value} onChange={e=>{const v=e.target.value.replace(/\D/g,'').slice(0,6);onChange(v);if(autoSubmit&&v.length===6)window.setTimeout(()=>e.target.form?.requestSubmit(),0)}}/>
 </label>;
}

export function AuthFlow(){
 const{session,busy,run,signOut}=useApp();
 const[username,setUsername]=useState('');const[password,setPassword]=useState('');const[code,setCode]=useState('');
 const[enrol,setEnrol]=useState<{enrolmentId:string;secret:string;qr:string}|null>(null);
 const stage=session.stage;
 const step=stage==='ANONYMOUS'||stage==='CHANGE_PASSWORD'?1:2;
 const submit=(fn:()=>Promise<void>)=>(e:React.FormEvent)=>{e.preventDefault();void run(fn).then(ok=>{if(!ok)setCode('')})};

 return <main className="auth">
  <div className="auth-col">
   <Wordmark large/>
   <div className="auth-card">
    {stage!=='ANONYMOUS'&&<ol className="steps" aria-label="Sign-in steps">
     <li className={step===1?'current':'done'} aria-current={step===1?'step':undefined}>1 · {stage==='CHANGE_PASSWORD'?'New password':'Password'}</li>
     <li className={step===2?'current':''} aria-current={step===2?'step':undefined}>2 · Authenticator</li>
    </ol>}

    {stage==='ANONYMOUS'&&<form className="form" onSubmit={submit(async()=>{await api('/auth/login','POST',{username,password});setPassword('')})}>
     <h1>Sign in</h1>
     <label className="field">Username<input className="input" autoComplete="username" autoFocus required value={username} onChange={e=>setUsername(e.target.value)}/></label>
     <label className="field">Password<input className="input" type="password" autoComplete="current-password" required value={password} onChange={e=>setPassword(e.target.value)}/></label>
     <button className="btn primary lg block" disabled={busy}>Continue</button>
     <p className="small" style={{textAlign:'center'}}>Contact your administrator for an account or help signing in.</p>
    </form>}

    {stage==='CHANGE_PASSWORD'&&<form className="form" onSubmit={submit(async()=>{await api('/auth/required-password-change','POST',{newPassword:password});setPassword('')})}>
     <h1>Choose your password</h1>
     <p className="sub">Replace your temporary password before continuing.</p>
     <label className="field">New password<span className="hint">15–128 characters. A short sentence works well.</span>
      <input className="input" type="password" autoComplete="new-password" autoFocus minLength={15} maxLength={128} required value={password} onChange={e=>setPassword(e.target.value)}/></label>
     <p className="small" aria-live="polite">{password.length===0?'':password.length<15?`${15-password.length} more character${15-password.length===1?'':'s'} needed`:'Length looks good'}</p>
     <button className="btn primary lg block" disabled={busy||password.length<15}>Save password</button>
    </form>}

    {stage==='ENROL_MFA'&&(!enrol?<div className="form">
      <h1>Set up your authenticator</h1>
      <p className="sub">beam requires a code from an authenticator app (Google Authenticator or similar) each time you sign in.</p>
      <button type="button" className="btn primary lg block" disabled={busy} autoFocus onClick={()=>void run(async()=>{
       const data=await api<{enrolmentId:string;secret:string;otpauthUri:string}>('/auth/mfa/enrolment','POST',{});
       setEnrol({...data,qr:await QRCode.toDataURL(data.otpauthUri,{margin:1,width:400,color:{dark:'#0f1720',light:'#ffffff'}})});
      })}>Show setup code</button>
     </div>:
     <form className="form" onSubmit={submit(async()=>{await api('/auth/mfa/enrolment/confirm','POST',{enrolmentId:enrol.enrolmentId,code});setEnrol(null);setCode('')})}>
      <h1>Scan with your app</h1>
      <img className="qr" src={enrol.qr} alt="Authenticator setup QR code"/>
      <details><summary className="small" style={{cursor:'pointer'}}>Can’t scan? Enter the key manually</summary><p className="secret" style={{marginTop:8}}><code>{enrol.secret}</code></p></details>
      <CodeInput value={code} onChange={setCode}/>
      <button className="btn primary lg block" disabled={busy||code.length!==6}>Confirm</button>
     </form>)}

    {stage==='VERIFY_MFA'&&<form className="form" onSubmit={submit(async()=>{await api('/auth/mfa/verify','POST',{code});setCode('')})}>
     <h1>Authenticator code</h1>
     <p className="sub">Open your authenticator app and enter the code for beam.</p>
     <CodeInput value={code} onChange={setCode}/>
     <span className="small">Submits automatically after the sixth digit.</span>
     <button className="btn primary lg block" disabled={busy||code.length!==6}>Verify</button>
    </form>}

    {stage!=='ANONYMOUS'&&<button type="button" className="btn block" disabled={busy} onClick={()=>{setEnrol(null);setCode('');setPassword('');signOut()}}>Use a different account</button>}
   </div>
   <span className="small">Your configured providers, connected to Stremio.</span>
  </div>
 </main>;
}
