import {SearchHistory} from './search-history';
import React,{useCallback,useEffect,useState} from 'react';
import{api,copyText,duration,friendly,connectionLabel,type CacheInventory,type CachePolicy,type CacheUsage,type ProwlarrSettings,type User}from'./api';
import{useApp}from'./context';
import{Icon,Menu,Modal,Pill,useHashRoute,Wordmark}from'./ui';

type Span={traceId:string;spanId:string;parentSpanId:string;name:string;startedAt:number;durationMs:number;status:string;attributes:Record<string,string>};
type Timer={stage:string;outcome:string;count:number;meanMs:number;maxMs:number;p95Ms:number;p50Ms:number;p99Ms:number};
type Snapshot={retention:{maxSpans:number;maxAgeSeconds:number;persistent:boolean};timers:Timer[];cache:Record<string,number>;spans:Span[];cacheCounters:{cache:string;result:string;count:number}[];discovery:{inFlight:number;queued:number;coalesced:number};historyWriteFailures:number;inFlight:Record<string,number>};
type Data={users:User[];prowlarr:ProwlarrSettings;cache:{policy:CachePolicy;usage:CacheUsage};inventory:CacheInventory};

const TABS:[string,string][]=[['','Overview'],['discovery','Discovery'],['caches','Caches'],['users','Users'],['security','Security'],['history','Search history'],['traces','Traces']];
const ROOT='0000000000000000';

export function AdminApp(){
 const{busy,signOut,version,toast}=useApp();
 const[route]=useHashRoute();
 const[data,setData]=useState<Data|null>(null);
 const[prowlarrStatus,setProwlarrStatus]=useState<string|null>(null);
 useEffect(()=>{
  let live=true;
  Promise.all([api<User[]>('/admin/users'),api<ProwlarrSettings>('/admin/prowlarr'),api<{policy:CachePolicy;usage:CacheUsage}>('/admin/metadata-cache'),api<CacheInventory>('/admin/caches')])
   .then(([users,prowlarr,cache,inventory])=>{if(live)setData({users,prowlarr,cache,inventory})}).catch(e=>toast(friendly(e),'error'));
  return()=>{live=false};
 },[version,toast]);
 const tab=TABS.some(([id])=>id===route)?route:'';
 return <div className="wrap">
  <header className="topbar">
   <div className="topbar-left">
    <span className="row" style={{gap:10}}><Wordmark href="#/"/><span className="badge-admin">ADMIN</span></span>
    <nav className="nav" aria-label="Admin">{TABS.map(([id,label])=><a key={id} href={'#/'+id} aria-current={tab===id?'page':undefined}>{label}</a>)}</nav>
   </div>
   <button type="button" className="btn" disabled={busy} onClick={signOut}>Sign out</button>
  </header>
  <MfaSecurity settingsVisible={tab==='security'}/>
  {!data?<div className="loading" style={{minHeight:240}}><span className="pulse"/></div>:
   tab===''?<Overview data={data} prowlarrStatus={prowlarrStatus}/>:
   tab==='discovery'?<Discovery settings={data.prowlarr} onVerified={setProwlarrStatus} status={prowlarrStatus}/>:
   tab==='caches'?<Caches data={data}/>:
   tab==='users'?<Users users={data.users}/>:
   tab==='security'?null:tab==='history'?<SearchHistory/>:<Traces/>}
 </div>;
}

function Hero({title,lede}:{title:string;lede:string}){
 return <section className="hero" style={{paddingTop:12}}><div className="hero-text"><h1>{title}</h1><p className="lede">{lede}</p></div></section>;
}

function useTelemetry(auto:boolean){
 const[snap,setSnap]=useState<Snapshot|null>(null);const[error,setError]=useState('');const[loading,setLoading]=useState(false);
 const load=useCallback(async()=>{setLoading(true);try{setSnap(await api<Snapshot>('/admin/telemetry'));setError('')}catch(e){setError(friendly(e))}finally{setLoading(false)}},[]);
 useEffect(()=>{void load();if(!auto)return;const t=window.setInterval(()=>{if(document.visibilityState==='visible')void load()},15000);return()=>window.clearInterval(t)},[load,auto]);
 return{snap,error,loading,load};
}

function Overview({data,prowlarrStatus}:{data:Data;prowlarrStatus:string|null}){
 const{snap,error}=useTelemetry(true);
 const usedMb=data.cache.usage.payloadBytes/1e6;const pct=Math.min(100,usedMb/data.cache.policy.maxSizeMb*100);
 const pending=data.users.filter(u=>!u.mfa_enabled).length;
 const linkPolicies=data.inventory.providerLinkTtlSeconds;
 const stages=Object.values((snap?.timers||[]).reduce<Record<string,Timer>>((acc,t)=>{if(!acc[t.stage]||acc[t.stage].count<t.count)acc[t.stage]=t;return acc},{})).sort((a,b)=>b.p95Ms-a.p95Ms);
 const top=Math.max(1,...stages.map(s=>s.p95Ms));
 const p=prowlarrStatus?connectionLabel(prowlarrStatus):null;
 return <>
  <Hero title="System overview" lede="Everything shared by all users, in one place. Counters reset when beam restarts."/>
  <section aria-label="Health" className="grid-tiles">
   <a className="card tight" href="#/discovery" style={{textDecoration:'none'}}>
    <span className="eyebrow">Prowlarr discovery</span>
    <span className="tile-value">{!data.prowlarr.enabled?<Pill tone="idle">Disabled</Pill>:p?<Pill tone={p.tone}>{p.label}</Pill>:<Pill tone={data.prowlarr.credentialConfigured?'good':'warn'}>{data.prowlarr.credentialConfigured?'Enabled':'Needs API key'}</Pill>}</span>
    <span className="small">{data.prowlarr.mode==='STRUCTURED'?'Structured':'Generic'} search{p?'':' · not checked this session'}</span>
   </a>
   <a className="card tight" href="#/caches" style={{textDecoration:'none'}}>
    <span className="eyebrow">Metadata cache</span>
    <span className="tile-value">{usedMb.toFixed(1)} <small>of {data.cache.policy.maxSizeMb.toLocaleString()} MB</small></span>
    <span className="meter" role="img" aria-label={`${Math.round(pct)} percent used`}><span style={{width:pct+'%'}}/></span>
   </a>
   <a className="card tight" href="#/caches" style={{textDecoration:'none'}}>
    <span className="eyebrow">Link retention</span>
    <span className="tile-value">{Object.keys(linkPolicies).length} providers</span>
    <span className="small">{Object.entries(linkPolicies).map(([name,seconds])=>`${name}: ${duration(seconds)}`).join("; ")}</span>
   </a>
   <a className="card tight" href="#/users" style={{textDecoration:'none'}}>
    <span className="eyebrow">Users</span>
    <span className="tile-value">{data.users.length}</span>
    <span className="small" style={pending?{color:'var(--warn-ink)'}:undefined}>{pending?`${pending} without an enrolled authenticator`:'Everyone has MFA set up'}</span>
   </a>
  </section>
  <section className="card" aria-labelledby="tm-h">
   <div className="card-head"><h2 id="tm-h" style={{fontSize:20}}>Where requests spend time</h2><span className="small">Recent p95 per stage · refreshes every 15 s</span></div>
   {error?<p className="small">{error}</p>:!snap?<p className="small">Loading…</p>:stages.length===0?<p className="small">No requests yet. Open a title in Stremio, then come back.</p>:
    <div className="bars">{stages.map(s=><div key={s.stage} className="bar-row">
     <span>{s.stage}</span>
     <span className="track"><span className={'fill'+(s.p95Ms/top>.6?' hot':'')} style={{width:Math.max(2,s.p95Ms/top*100)+'%'}}/></span>
     <span className="num">{s.p95Ms<10?s.p95Ms.toFixed(1):Math.round(s.p95Ms).toLocaleString()} ms</span>
    </div>)}</div>}
   <a href="#/traces" style={{alignSelf:'flex-start',fontSize:14,fontWeight:500}}>Open recent traces →</a>
  </section>
 </>;
}

function Discovery({settings,status,onVerified}:{settings:ProwlarrSettings;status:string|null;onVerified:(s:string)=>void}){
 const{busy,run}=useApp();
 const[form,setForm]=useState(settings);const[key,setKey]=useState('');
 const s=status?connectionLabel(status):null;
 return <>
  <Hero title="Discovery" lede="One Prowlarr connection, shared by every user. Movies and single episodes search Prowlarr, then keep only files the provider already has cached."/>
  <form className="card lift" style={{maxWidth:720}} onSubmit={e=>{e.preventDefault();void run(async()=>{
   await api('/admin/prowlarr','PUT',{baseUrl:form.baseUrl,enabled:form.enabled,mode:form.mode,...(key?{apiKey:key}:{})});setKey('');
  },'Prowlarr settings saved.')}}>
   <div className="card-head"><h2>Prowlarr</h2>{s&&<Pill tone={s.tone}>{s.label}</Pill>}</div>
   <label className="field">Base URL<input className="input" type="url" required value={form.baseUrl} placeholder="http://prowlarr:9696" onChange={e=>setForm({...form,baseUrl:e.target.value})}/></label>
   <label className="field">API key{settings.credentialConfigured&&<span className="hint">Saved and encrypted. Leave blank to keep it.</span>}
    <input className="input" type="password" autoComplete="off" required={!settings.credentialConfigured} value={key} placeholder={settings.credentialConfigured?'••••••••••••':''} onChange={e=>setKey(e.target.value)}/></label>
   <fieldset className="group" style={{padding:16}}><legend>Search mode</legend>
    <div className="row">{(['STRUCTURED','GENERIC'] as const).map(m=><button key={m} type="button" className="preset" aria-pressed={form.mode===m} onClick={()=>setForm({...form,mode:m})}>{m==='STRUCTURED'?'Structured':'Generic'}</button>)}</div>
    <span className="small">{form.mode==='STRUCTURED'?'Uses title text with structured season and episode fields where supported. Specials use a generic text search.':'Searches by title text. Movies with apostrophes may also try a second spelling.'}</span>
   </fieldset>
   <label className="check"><input type="checkbox" checked={form.enabled} onChange={e=>setForm({...form,enabled:e.target.checked})}/>Enable discovery</label>
   <p className="small">Series discovery searches both the requested episode and its season.</p>
   <div className="row">
    <button className="btn primary" disabled={busy}>Save settings</button>
    <button type="button" className="btn" disabled={busy||!settings.credentialConfigured} onClick={()=>void run(async()=>{const r=await api<{status:string}>('/admin/prowlarr/verify','POST',{});onVerified(r.status)},'Connection checked.')}><Icon name="refresh"/>Check saved connection</button>
   </div>
  </form>
 </>;
}

function Caches({data}:{data:Data}){
 const{busy,run,ask,toast}=useApp();
 const[policy,setPolicy]=useState(data.cache.policy);
 const u=data.cache.usage;const inv=data.inventory;
 const num=(k:keyof CachePolicy,label:string,max:number,hint?:string)=><label className="field">{label}{hint&&<span className="hint">{hint}</span>}
  <input className="input" type="number" required min={1} max={max} step={1} value={policy[k]} onChange={e=>setPolicy({...policy,[k]:Number(e.target.value)})}/></label>;
 const clear=(id:string,name:string)=>run(async()=>{const r=await api<{deletedRows:number}>('/admin/caches/'+id+'/clear','POST',{});toast(`${name} cleared: ${r.deletedRows.toLocaleString()} rows removed.`)});
 return <>
  <Hero title="Caches" lede="Clearing a cache affects every user. Saved settings are kept. Pause searches first, because requests already running can refill a cleared cache."/>
  <div className="split">
   <section className="card main" aria-labelledby="clr-h">
    <h2 id="clr-h" style={{fontSize:20}}>Stored caches</h2>
    <ul className="list">{inv.caches.map(c=><li key={c.id}>
     <span className="grow">{c.name}</span><span className="num-muted">{c.storedRows.toLocaleString()} rows{c.expiredRows!==null?` ? ${c.expiredRows} expired`:""}{c.payloadBytes!==null?` ? ${(c.payloadBytes/1e6).toFixed(2)} MB`:""}</span>
     <button type="button" className="btn sm" disabled={busy} onClick={()=>ask({title:`Clear ${c.name}?`,body:'This removes it for every user. It refills as people search again.',action:'Clear',danger:true,run:()=>void clear(c.id,c.name)})}>Clear…</button>
    </li>)}</ul>
    <p className="small">Provider-specific rows are subsets of the all-provider rows. Counts include expired rows waiting for cleanup. beam can’t clear the provider’s own cache.</p>
    <button type="button" className="btn danger" style={{alignSelf:'flex-start'}} disabled={busy} onClick={()=>ask({title:'Clear every cache?',body:'Removes all stored cache entries for every user. Subsequent requests may take longer while caches are rebuilt. In-progress requests may repopulate them.',action:'Clear all',danger:true,
     run:()=>void run(async()=>{let n=0;for(const c of inv.caches){n+=(await api<{deletedRows:number}>('/admin/caches/'+c.id+'/clear','POST',{})).deletedRows}toast(`All caches cleared: ${n.toLocaleString()} rows removed.`)})})}>Clear all caches…</button>
    <div className="callout info"><Icon name="info" size={18}/><div>Provider link retention: {Object.entries(inv.providerLinkTtlSeconds).map(([name,seconds])=>`${name}: ${duration(seconds)}`).join("; ")}. Provider URLs may expire sooner. Changing preferences or credentials still invalidates results. Clear the user torrent cache to get fresh links on the next request.</div></div>
   </section>
   <form className="card side" onSubmit={e=>{e.preventDefault();void run(async()=>{await api('/admin/metadata-cache','PUT',policy)},'Cache policy saved. Limits apply immediately.')}}>
    <h2 style={{fontSize:20}}>Metadata policy</h2>
    <p className="sub">{(u.payloadBytes/1e6).toFixed(2)} MB · {u.entries.toLocaleString()} entries ({u.titles.toLocaleString()} titles, {u.episodes.toLocaleString()} episodes)</p>
    {num('maxSizeMb','Maximum size (MB)',10000)}
    {num('maxEntries','Maximum entries',1000000)}
    <div className="fields-2">
     {num('ttlSeconds','Series freshness (s)',31536000,duration(policy.ttlSeconds))}
     {num('movieTtlSeconds','Movie freshness (s)',31536000,duration(policy.movieTtlSeconds))}
    </div>
    {num('retrySeconds','Retry cooldown (s)',86400,duration(policy.retrySeconds))}
    <details><summary className="small" style={{cursor:'pointer'}}>How eviction works</summary>
     <p className="small" style={{marginTop:8}}>Least recently used first. A series and its episodes leave together. Lowering a limit can evict immediately; metadata is fetched again when needed. Size measures the stored metadata, not the database file. A series bigger than either limit is served without caching. Shared SQLite allocation: {(u.databaseBytes/1e6).toFixed(2)} MB, {(u.reusableDatabaseBytes/1e6).toFixed(2)} MB reusable. Retry records: {u.retryRecords} of at most 2,000.</p>
    </details>
    <button className="btn primary" style={{alignSelf:'flex-start'}} disabled={busy}>Save policy</button>
   </form>
  </div>
 </>;
}

function Users({users}:{users:User[]}){
 const{busy,run,ask,toast}=useApp();
 const[username,setUsername]=useState('');const[temp,setTemp]=useState<{user:string;password:string}|null>(null);
 return <>
  <Hero title="Users" lede="People replace their temporary password, then set up an authenticator if user MFA is required."/>
  <div className="split">
   <section className="card main" aria-labelledby="ul-h">
    <h2 id="ul-h" style={{fontSize:20}}>Accounts</h2>
    {users.length===0?<p className="small">No users yet.</p>:<ul className="list">{users.map(u=><li key={u.id}>
     <span className="grow" style={{fontWeight:500}}>{u.username}</span>
     {u.change_password?<Pill tone="idle">Temporary password</Pill>:null}
     <Pill tone={u.mfa_enabled?'good':'warn'}>{u.mfa_enabled?'Authenticator enrolled':'No authenticator'}</Pill>
     <Menu label={`Recovery options for ${u.username}`} items={[
      {label:'Issue temporary password…',onSelect:()=>ask({title:`New temporary password for ${u.username}?`,body:'Their current password stops working and they’re signed out everywhere.',action:'Issue password',
       run:()=>void run(async()=>{const r=await api<{temporaryPassword:string}>('/admin/users/'+u.id+'/temporary-password','POST',{});setTemp({user:u.username,password:r.temporaryPassword})})})},
      {label:'Reset MFA…',danger:true,onSelect:()=>ask({title:`Reset MFA for ${u.username}?`,body:'They’re signed out everywhere and must set up their authenticator again.',action:'Reset MFA',danger:true,
       run:()=>void run(async()=>{await api('/admin/users/'+u.id+'/mfa-reset','POST',{})},'MFA reset. They’ll set it up at next sign-in.')})}
     ]}/>
    </li>)}</ul>}
   </section>
   <form className="card side" onSubmit={e=>{e.preventDefault();const name=username;void run(async()=>{const r=await api<{temporaryPassword:string}>('/admin/users','POST',{username:name});setTemp({user:name,password:r.temporaryPassword});setUsername('')})}}>
    <h2 style={{fontSize:20}}>Add user</h2>
    <label className="field">Username<span className="hint">3–32 letters, numbers, dots, dashes or underscores.</span>
     <input className="input" required minLength={3} maxLength={32} pattern="[a-zA-Z0-9._-]+" value={username} onChange={e=>setUsername(e.target.value)}/></label>
    <button className="btn primary" style={{alignSelf:'flex-start'}} disabled={busy}>Create user</button>
   </form>
  </div>
  <Modal open={!!temp} onClose={()=>setTemp(null)} labelledBy="temp-title">
   {temp&&<>
    <h2 id="temp-title">Temporary password</h2>
    <p className="sub">For <strong>{temp.user}</strong>. Shown once. Send it privately; it expires after 24 hours.</p>
    <p className="secret"><code>{temp.password}</code></p>
    <div className="row end">
     <button type="button" className="btn" onClick={async()=>toast(await copyText(temp.password)?'Copied.':'Copy isn’t available here. Select the text and copy it manually.',)}><Icon name="copy"/>Copy</button>
     <button type="button" className="btn primary" onClick={()=>setTemp(null)}>Done</button>
    </div>
   </>}
  </Modal>
 </>;
}

function Traces(){
 const{snap,error,loading,load}=useTelemetry(false);
 const roots=snap?.spans.filter(s=>s.parentSpanId===ROOT).slice(0,30)||[];
 return <>
  <Hero title="Traces" lede="Where requests spend time: metadata, Cinemeta, Prowlarr and the provider. No titles, identities, keys or URLs are recorded."/>
  <div className="row"><button type="button" className="btn primary" disabled={loading} onClick={()=>void load()}><Icon name="refresh"/>{loading?'Loading…':'Refresh'}</button>
   {snap&&<span className="small">Metadata hits {snap.cache.HIT||0} · misses {snap.cache.MISS||0}</span>}</div>
  {error&&<div className="callout bad" role="alert">{error}</div>}
  {snap&&<>
   <section className="card"><h2 style={{fontSize:20}}>Cache and discovery activity</h2>
    <p>Discovery in flight: {snap.discovery.inFlight} ? queued: {snap.discovery.queued} ? shared searches: {snap.discovery.coalesced}</p>
    <p>History write failures: {snap.historyWriteFailures}</p>
    <p>{Object.entries(snap.inFlight).filter(([,count])=>count>0).map(([stage,count])=>stage+": "+count+" active").join(" ? ")||"No active measured stages at this snapshot."}</p>
    <ul>{snap.cacheCounters.map(c=><li key={c.cache+c.result}>{c.cache}: {c.result} {c.count}</li>)}</ul>
   </section>
   <section className="card"><h2 style={{fontSize:20}}>Stage timings</h2>
    <div className="table-scroll"><table className="data"><thead><tr><th>Stage</th><th>Outcome</th><th className="num">Count</th><th className="num">Mean ms</th><th className="num">Median ms</th><th className="num">p95 ms</th><th className="num">p99 ms</th><th className="num">Max ms</th></tr></thead>
     <tbody>{snap.timers.map(t=><tr key={t.stage+t.outcome}><td>{t.stage}</td><td>{t.outcome}</td><td className="num">{t.count}</td><td className="num">{t.meanMs.toFixed(1)}</td><td className="num">{t.p50Ms.toFixed(1)}</td><td className="num">{t.p95Ms.toFixed(1)}</td><td className="num">{t.p99Ms.toFixed(1)}</td><td className="num">{t.maxMs.toFixed(1)}</td></tr>)}</tbody></table></div>
   </section>
   <section className="section">
    <h2 style={{fontSize:20}}>Recent requests</h2>
    <p className="small">Up to {snap.retention.maxSpans.toLocaleString()} spans kept in memory for {duration(snap.retention.maxAgeSeconds)}; a restart clears them. Parent durations include their children, so don’t add them up. Prowlarr time includes waiting on indexers.</p>
    {roots.length===0?<div className="empty"><p>No completed traces yet. Open a title in Stremio, then refresh.</p></div>:
     roots.map(root=>{
      const spans=snap.spans.filter(s=>s.traceId===root.traceId).sort((a,b)=>a.startedAt-b.startedAt);
      const outcome=root.attributes['beam.outcome'];
      return <details key={root.spanId} className="trace"><summary>
       <span className="num-muted">{new Date(root.startedAt).toLocaleTimeString()}</span><strong>{root.name}</strong>
       <span className="num-muted">{root.durationMs.toFixed(0)} ms</span>{outcome&&<Pill tone={/SUCCESS|HIT|CONNECTED|CANDIDATES/.test(outcome)?'good':'warn'}>{outcome}</Pill>}
      </summary><div className="inner">
       <div className="bars">{spans.map(s=><div key={s.spanId} className="bar-row" title={Object.entries(s.attributes).map(([k,v])=>`${k}: ${v}`).join(' · ')}>
        <span>{s.name}</span>
        <span className="track" style={{position:'relative'}}><span className="fill" style={{position:'absolute',left:((s.startedAt-root.startedAt)/Math.max(1,root.durationMs)*100)+'%',width:Math.max(1,s.durationMs/Math.max(1,root.durationMs)*100)+'%'}}/></span>
        <span className="num">{s.durationMs.toFixed(1)} ms</span>
       </div>)}</div>
       <p className="small">Trace <code>{root.traceId}</code></p>
      </div></details>;
     })}
   </section>
  </>}
 </>;
}


type MfaPolicy={requireAdminMfa:boolean;requireUserMfa:boolean;revision:number;showReminder:boolean};
function MfaSecurity({settingsVisible}:{settingsVisible:boolean}){
 const{busy,run,version,toast}=useApp();
 const[policy,setPolicy]=useState<MfaPolicy|null>(null);
 const[adminRequired,setAdminRequired]=useState(false);
 const[usersRequired,setUsersRequired]=useState(false);
 useEffect(()=>{let live=true;api<MfaPolicy>('/admin/security/mfa').then(p=>{if(live){setPolicy(p);setAdminRequired(p.requireAdminMfa);setUsersRequired(p.requireUserMfa)}}).catch(e=>toast(friendly(e),'error'));return()=>{live=false}},[version,toast]);
 if(!policy)return null;
 const audience=!policy.requireAdminMfa&&!policy.requireUserMfa?'admin and users':!policy.requireAdminMfa?'admin':'users';
 return <>
  {policy.showReminder&&<aside className="callout" role="status">
   <div className="row"><span>For improved security, enable MFA for {audience}.</span><a className="btn" href="#/security">Security settings</a>
    <button type="button" className="btn" disabled={busy} onClick={()=>void run(async()=>{await api('/admin/security/mfa/dismiss-reminder','POST')})}>Dismiss</button></div>
  </aside>}
  {settingsVisible&&<section className="card">
   <h1>Security</h1><p>Require an authenticator code when signing in. Both requirements default to off.</p>
   <form className="form" onSubmit={e=>{e.preventDefault();void run(async()=>{await api('/admin/security/mfa','PUT',{requireAdminMfa:adminRequired,requireUserMfa:usersRequired})},'MFA policy saved. Accounts affected by the change must sign in again.')}}>
    <label><input type="checkbox" checked={adminRequired} onChange={e=>setAdminRequired(e.target.checked)}/> Require MFA for the admin</label>
    <label><input type="checkbox" checked={usersRequired} onChange={e=>setUsersRequired(e.target.checked)}/> Require MFA for all users</label>
    <p className="small">Changing a requirement signs out accounts with that role. Enabling it requires enrolment or verification on their next login. Disabling it skips MFA but keeps existing authenticators for later reuse. Users without an authenticator must enrol before using their addon when user MFA is required.</p>
    <button className="btn primary" disabled={busy||(adminRequired===policy.requireAdminMfa&&usersRequired===policy.requireUserMfa)}>Save security settings</button>
   </form>
  </section>}
 </>;
}
