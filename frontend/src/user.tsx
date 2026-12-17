import React,{useEffect,useMemo,useState} from 'react';
import{api,ago,connectionLabel,copyText,friendly,maskUrl,LOW_QUALITY_SOURCES,RESOLUTIONS,SOURCES,type Config,type Links,type Provider}from'./api';
import{useApp}from'./context';
import{Icon,Menu,Pill,useHashRoute,Wordmark}from'./ui';

function Header({route}:{route:string}){
 const{session,busy,signOut}=useApp();
 return <header className="topbar">
  <div className="topbar-left">
   <Wordmark href="#/"/>
   <nav className="nav" aria-label="Main">
    <a href="#/" aria-current={route===''?'page':undefined}>Addons</a>
    <a href="#/config/new" aria-current={route==='config/new'?'page':undefined}>New configuration</a>
    <a href="#/account" aria-current={route==='account'?'page':undefined}>Account</a>
   </nav>
  </div>
  <div className="who">
   <span className="chip-user"><span className="avatar" aria-hidden="true">{session.account?.username.slice(0,1)}</span>{session.account?.username}</span>
   <button type="button" className="btn" disabled={busy} onClick={signOut}>Sign out</button>
  </div>
 </header>;
}

export function UserApp(){
 const{version,toast}=useApp();
 const[route,go]=useHashRoute();
 const[configs,setConfigs]=useState<Config[]|null>(null);
 const[providers,setProviders]=useState<Provider[]>([]);
 useEffect(()=>{
  let live=true;
  Promise.all([api<Config[]>('/configurations'),api<Provider[]>('/providers')])
   .then(([c,p])=>{if(live){setConfigs(c);setProviders(p)}}).catch(e=>toast(friendly(e),'error'));
  return()=>{live=false};
 },[version,toast]);
 const editId=route.startsWith('config/')?route.slice(7):null;
 return <div className="wrap">
  <Header route={route}/>
  {route==='account'?<Account/>:
   editId!==null?(configs?<ConfigEditor key={editId} config={editId==='new'?null:configs.find(c=>c.id===editId)??null} missing={editId!=='new'&&!configs.some(c=>c.id===editId)} providers={providers} done={()=>go('')}/>:null):
   <Addons configs={configs} providers={providers}/>}
 </div>;
}

function summary(c:Config):string[]{
 const tags:string[]=[];
 tags.push(c.maxFileSizeBytes?`Up to ${+(c.maxFileSizeBytes/1e9).toFixed(3)} GB`:'No size limit');
 const ex=c.excludedSources;
 if(ex.length===0)tags.push('All sources');
 else if(ex.length===LOW_QUALITY_SOURCES.length&&LOW_QUALITY_SOURCES.every(s=>ex.includes(s)))tags.push('No cam / screener');
 else tags.push(`${ex.length} source${ex.length===1?'':'s'} blocked`);
 const res=RESOLUTIONS.filter(r=>r!=='UNKNOWN'&&!c.excludedResolutions.includes(r));
 tags.push(res.length?res.join(' · '):'No resolutions');
 tags.push(`${c.maxStreamsPerResolution} per resolution`);
 return tags;
}

function Addons({configs,providers}:{configs:Config[]|null;providers:Provider[]}){
 return <>
  <section className="hero">
   <div className="hero-text">
    <h1>Your addons</h1>
    <p className="lede">Each configuration is a Stremio addon with its own provider and filters. beam finds cached movies and episodes, including episodes in supported season packs.</p>
   </div>
   <a className="btn primary lg" href="#/config/new"><Icon name="plus"/>New configuration</a>
  </section>
  {configs===null?<div className="loading" style={{minHeight:200}}><span className="pulse"/></div>:
   configs.length===0?<div className="empty"><h2>No addons yet</h2><p>Create a configuration with your provider key, then install it in Stremio.</p><a className="btn primary" href="#/config/new">Create your first configuration</a></div>:
   <section aria-label="Configurations" className="grid-cards">{configs.map(c=><ConfigCard key={c.id} c={c} providerName={providers.find(p=>p.id===c.provider)?.name||c.provider}/>)}</section>}
 </>;
}

function ConfigCard({c,providerName}:{c:Config;providerName:string}){
 const{busy,run,ask,toast,session}=useApp();
 const[premium,setPremium]=useState<boolean|undefined>(undefined);
 const[links,setLinks]=useState<Links|null>(null);
 const[tab,setTab]=useState<'main'|'lan'>('main');
 const[reveal,setReveal]=useState(false);
 const status=connectionLabel(c.connectionStatus,premium);
 const broken=c.connectionStatus==='INVALID_CREDENTIALS';
 const insecure=!!session.security?.insecureHttp;
 const fetchLinks=async()=>{const l=await api<Links>('/configurations/'+c.id+'/installation');setLinks(l);return l};
 const verify=()=>void run(async()=>{
  const r=await api<{status:string;premiumActive?:boolean}>('/configurations/'+c.id+'/verify','POST',{});
  setPremium(r.premiumActive);
  toast(r.status==='CONNECTED'?`Connected. Premium subscription ${r.premiumActive?'active':'not active'}.`:`Connection check: ${connectionLabel(r.status).label}.`,r.status==='CONNECTED'?'ok':'error');
 });
 const url=links?(tab==='lan'&&links.lanManifestUrl?links.lanManifestUrl:links.manifestUrl):'';
 return <article className="card lift">
  <div className="card-head">
   <div className="card-title"><h2>{c.name}</h2><span className="sub">{providerName}{c.checkedAt?` · checked ${ago(c.checkedAt)}`:''}</span></div>
   <Pill tone={status.tone}>{status.label}</Pill>
  </div>
  <div className="tags">{summary(c).map(t=><span key={t} className="tag">{t}</span>)}</div>

  {broken&&<div className="callout warn"><Icon name="warn" size={20}/><div><strong>{providerName} rejected the saved key.</strong><br/><span className="sub">Stremio gets no streams from this addon until the key is replaced. Your filters are kept.</span></div></div>}

  {links&&<div className="install">
   {links.lanManifestUrl&&<div className="tabs" role="tablist" aria-label="Install on">
    <button type="button" role="tab" aria-selected={tab==='main'} onClick={()=>{setTab('main');setReveal(false)}}>{insecure?'HTTP':'HTTPS'}</button>
    <button type="button" role="tab" aria-selected={tab==='lan'} onClick={()=>{setTab('lan');setReveal(false)}}>Alternative HTTP URL</button>
   </div>}
   <div className="row">
    <code className={'urlbox'+(reveal?' revealed':'')}>{reveal?url:maskUrl(url)}</code>
    <button type="button" className="btn icon" aria-label={reveal?'Hide full URL':'Show full URL'} aria-pressed={reveal} onClick={()=>setReveal(!reveal)}><Icon name={reveal?'eyeOff':'eye'} size={18}/></button>
    <button type="button" className="btn" onClick={async()=>{if(await copyText(url))toast('Link copied. Keep it private.');else{setReveal(true);toast('Copy isn’t available here. Select the link and copy it manually.','error')}}}><Icon name="copy"/>Copy</button>
   </div>
   <span className="small">{tab==='lan'
    ?'Paste this URL into Stremio on a device that can reach the configured address. This URL uses unencrypted HTTP and contains your beam key. Keep it private.'
    :links.installUrl?'This link contains your beam key. Keep it private.':'Paste the full link into Stremio’s addon field. It contains your beam key, so keep it private.'}</span>
  </div>}

  <div className="row">
   {broken?<a className="btn primary" href={'#/config/'+c.id}>Replace provider key</a>:
    insecure?(!links&&<button type="button" className="btn primary" disabled={busy} onClick={()=>void run(async()=>{await fetchLinks()})}>Show install link</button>):
    <button type="button" className="btn primary" disabled={busy} onClick={()=>void run(async()=>{
     const l=links??await fetchLinks();
     if(l.installUrl)window.location.href=l.installUrl;
    })}>Install in Stremio</button>}
   {!links&&!broken&&!insecure&&<button type="button" className="btn" disabled={busy} onClick={()=>void run(async()=>{await fetchLinks()})}>Show link</button>}
   {!broken&&<a className="btn" href={'#/config/'+c.id}>Edit filters</a>}
   <button type="button" className="btn" disabled={busy} onClick={verify}>{broken?'Check again':'Check connection'}</button>
   <span className="push"><Menu label={`More actions for ${c.name}`} items={[
    ...(links?[{label:'Hide install link',onSelect:()=>{setLinks(null);setReveal(false)}}]:[]),
    {label:'Refresh cached links',onSelect:()=>void run(async()=>{await api('/configurations/'+c.id+'/refresh-streams','POST')},'Cached links invalidated. Reopen the title in Stremio to request fresh links.')},
    {label:'Edit configuration',onSelect:()=>{window.location.hash='/config/'+c.id}},
    {label:'Delete…',danger:true,onSelect:()=>ask({title:`Delete “${c.name}”?`,body:'Its addon link stops working straight away. Remove it from Stremio too.',action:'Delete',danger:true,
     run:()=>void run(async()=>{await api('/configurations/'+c.id,'DELETE')},'Configuration deleted.')})}
   ]}/></span>
  </div>
 </article>;
}

const SAMPLE:[string,string,number][]=[
 ['2160p','WEB',18.2],['2160p','WEB',9.6],['2160p','DISC',58.0],
 ['1080p','DISC',12.8],['1080p','WEB',6.1],['1080p','WEB',4.3],['1080p','WEB',2.9],['1080p','TELESYNC',2.1],
 ['720p','WEB',1.6],['720p','CAM',1.2]
];
const SIZE_PRESETS:[string,string][]=[['4','Up to 4 GB'],['15','Up to 15 GB'],['30','Up to 30 GB'],['','No limit']];

function Preview({maxGb,blocked,resOff,perRes}:{maxGb:number|null;blocked:string[];resOff:string[];perRes:number}){
 const rows=useMemo(()=>{
  // Mirrors StreamPresentation: filter, then order by resolution and ascending size, then cap per resolution.
  const order=(r:string)=>RESOLUTIONS.indexOf(r);
  const sorted=[...SAMPLE].sort((a,b)=>order(a[0])-order(b[0])||a[2]-b[2]);
  const per:Record<string,number>={};
  return sorted.map(([res,src,gb])=>{
   let why='';
   if(resOff.includes(res))why='Resolution off';
   else if(blocked.includes(src))why='Source blocked';
   else if(maxGb!==null&&gb>maxGb)why=`Over ${maxGb} GB`;
   else{per[res]=(per[res]||0)+1;if(per[res]>perRes)why=`Over ${perRes} per resolution`}
   return{res,src,gb,why};
  });
 },[maxGb,blocked,resOff,perRes]);
 const shown=rows.filter(r=>!r.why).length;
 return <aside className="preview" aria-labelledby="pv-h">
  <div className="row" style={{justifyContent:'space-between'}}><h2 id="pv-h">What Stremio will show</h2><span className="eyebrow">Sample releases</span></div>
  <div className="row" style={{alignItems:'baseline'}}><span className="count" aria-live="polite">{shown}</span><span>of {rows.length} pass your filters</span></div>
  <ul>{rows.map((r,i)=><li key={i} className={r.why?'':'shown'}><span className="res">{r.res}</span><span className="what">{r.src} · {r.gb.toFixed(1)} GB</span><span className="why">{r.why||'Shown'}</span></li>)}</ul>
  <p className="note">An illustrative list showing what each filter does. Real results depend on what Prowlarr finds and what your provider has cached.</p>
 </aside>;
}

function ConfigEditor({config,missing,providers,done}:{config:Config|null;missing:boolean;providers:Provider[];done:()=>void}){
 const{busy,run}=useApp();
 const[name,setName]=useState(config?.name??'');
 const[providerId,setProviderId]=useState(config?.provider??providers[0]?.id??'');
 const[key,setKey]=useState('');
 const[size,setSize]=useState(config?(config.maxFileSizeBytes?String(+(config.maxFileSizeBytes/1e9).toFixed(3)):''):'15');
 const[blocked,setBlocked]=useState<string[]>(config?.excludedSources??LOW_QUALITY_SOURCES);
 const[resOff,setResOff]=useState<string[]>(config?.excludedResolutions??[]);
 const[perRes,setPerRes]=useState(config?.maxStreamsPerResolution??3);
 const[fastResults,setFastResults]=useState(config?.fastResults??false);
 const[targetStreams,setTargetStreams]=useState(config?.targetStreams??3);
 useEffect(()=>{if(!providerId&&providers[0])setProviderId(providers[0].id)},[providers,providerId]);
 if(missing)return <div className="empty"><h2>Configuration not found</h2><p>It may have been deleted.</p><a className="btn" href="#/">Back to your addons</a></div>;
 const keyRequired=!config||config.provider!==providerId;
 const maxGb=size===''?null:Number(size);
 const toggle=(list:string[],set:(v:string[])=>void,v:string)=>set(list.includes(v)?list.filter(x=>x!==v):[...list,v]);
 const save=(e:React.FormEvent)=>{e.preventDefault();void run(async()=>{
  await api('/configurations'+(config?'/'+config.id:''),config?'PUT':'POST',{name,provider:providerId,...(key?{providerKey:key}:{}),
   maxFileSizeBytes:maxGb===null?null:Math.round(maxGb*1e9),excludedSources:blocked,excludedResolutions:resOff,maxStreamsPerResolution:perRes,
   fastResults:providerId==='torbox'&&fastResults,targetStreams});
  done();
 },config?'Saved. Your cached results were cleared so the new filters apply.':'Configuration created. Install it in Stremio from your addons.')};

 return <>
  <div className="row"><a className="btn sm" href="#/"><Icon name="back"/>Your addons</a></div>
  <div className="hero-text" style={{gap:8}}>
   <h1 style={{fontSize:'clamp(32px,5vw,44px)'}}>{config?config.name:'New configuration'}</h1>
   <p className="lede">{config?'Changes apply to this addon only. Saving clears your cached results so the next search uses the new filters.':'Each configuration becomes its own Stremio addon, with its own filters.'}</p>
  </div>
  <div className="split">
   <form className="main" onSubmit={save}>
    <fieldset className="group"><legend>Addon</legend>
     <div className="fields-2">
      <label className="field">Name<input className="input" required maxLength={80} value={name} placeholder="Living room TV" onChange={e=>setName(e.target.value)}/></label>
      <label className="field">Provider<select className="select" required value={providerId} onChange={e=>{setProviderId(e.target.value);setKey('')}}>{providers.map(p=><option key={p.id} value={p.id}>{p.name}</option>)}</select></label>
      {providerId==='torbox'&&<>
       <p className="note">TorBox playback URLs can contain your TorBox API key and are sent to your Stremio client. beam encrypts cached playback URLs at rest and keeps them private to your user and configuration. Keep playback URLs private; encryption in beam does not hide the key from your player.</p>
       <p className="note">Cached torrents may be added to your TorBox account; beam never queues uncached downloads. Cached link retention is set by the administrator. TorBox may expire links sooner.</p>
      </>}
     </div>
     <label className="field">Provider API key
      {!keyRequired&&<span className="hint">Saved and encrypted. Leave blank to keep it.</span>}
      <input className="input" type="password" autoComplete="off" required={keyRequired} value={key} placeholder={keyRequired?'Paste your API key':'••••••••••••'} onChange={e=>setKey(e.target.value)}/></label>
    </fieldset>

    {providerId==='torbox'&&<fieldset className="group"><legend>Fast results</legend>
     <label><input type="checkbox" checked={fastResults} onChange={e=>setFastResults(e.target.checked)}/> Return once enough playable streams are ready</label>
     {fastResults&&<label className="field">Target streams<input className="input" type="number" required min={1} max={Math.max(1,(5-resOff.length)*perRes)} value={targetStreams} onChange={e=>setTargetStreams(Number(e.target.value))}/></label>}
     <p className="note">Applies to this movie or episode after your filters. A faster response may miss a slower, better release. If fewer streams are found, beam returns those available. Remaining work stops; there is no background search.</p>
    </fieldset>}
    <fieldset className="group"><legend>Maximum file size</legend>
     <div className="row">{SIZE_PRESETS.map(([v,l])=><button key={l} type="button" className="preset" aria-pressed={size===v} onClick={()=>setSize(v)}>{l}</button>)}</div>
     <label className="field" style={{maxWidth:260}}>Custom limit (GB)<input className="input" type="number" min="0.001" step="0.001" placeholder="No limit" value={size} onChange={e=>setSize(e.target.value)}/></label>
     <span className="small">Applies to the file that plays, not the whole torrent.</span>
    </fieldset>

    <fieldset className="group"><legend>Release sources</legend>
     <div className="row" style={{justifyContent:'space-between'}}>
      <span className="sub">Filled chips are allowed. Tap to block or allow.</span>
      <button type="button" className="btn sm" onClick={()=>setBlocked([...new Set([...blocked,...LOW_QUALITY_SOURCES])])}>Block cam &amp; screener</button>
     </div>
     <div className="row">{SOURCES.map(s=><button key={s} type="button" className="toggle" aria-pressed={!blocked.includes(s)} onClick={()=>toggle(blocked,setBlocked,s)}>{s}</button>)}</div>
    </fieldset>

    <fieldset className="group"><legend>Resolutions</legend>
     <div className="row">{RESOLUTIONS.map(r=><button key={r} type="button" className="toggle" aria-pressed={!resOff.includes(r)} onClick={()=>toggle(resOff,setResOff,r)}>{r}</button>)}</div>
     <div className="row" style={{gap:12,paddingTop:6}}>
      <span id="per-l" style={{fontSize:14,fontWeight:500}}>Streams per resolution</span>
      <div className="stepper" role="group" aria-labelledby="per-l">
       <button type="button" aria-label="Fewer" disabled={perRes<=1} onClick={()=>setPerRes(Math.max(1,perRes-1))}>−</button>
       <output aria-live="polite">{perRes}</output>
       <button type="button" aria-label="More" disabled={perRes>=20} onClick={()=>setPerRes(Math.min(20,perRes+1))}>+</button>
      </div>
     </div>
    </fieldset>

    <div className="row">
     <button className="btn primary lg" disabled={busy}>{config?'Save configuration':'Create configuration'}</button>
     <a className="btn lg" href="#/">Cancel</a>
    </div>
   </form>
   <div className="side"><Preview maxGb={maxGb!==null&&!isNaN(maxGb)?maxGb:null} blocked={blocked} resOff={resOff} perRes={perRes}/></div>
  </div>
 </>;
}

function Account(){
 const{busy,run,ask,session}=useApp();
 const[newPassword,setNewPassword]=useState('');
 return <>
  <section className="hero"><div className="hero-text"><h1>Account &amp; security</h1><p className="lede">Sensitive changes require recent password authentication{session.account?.mfaRequired?' and an authenticator code':''}.</p></div></section>
  <div className="grid-tiles">
   <div className="card tight">
    <span className="eyebrow">beam key</span>
    <p>Part of every install link. Rotating it breaks all of your current Stremio installs.</p>
    <button type="button" className="btn danger" style={{alignSelf:'flex-start'}} disabled={busy} onClick={()=>ask({title:'Rotate your beam key?',body:'Every Stremio install stops working. Afterwards, get new install links from your addons and reinstall them.',action:'Rotate key',danger:true,
     run:()=>void run(async()=>{await api('/account/api-key/rotate','POST',{})},'Key rotated. Reinstall your addons with their new links.')})}>Rotate key…</button>
   </div>
   <form className="card tight" onSubmit={e=>{e.preventDefault();void run(async()=>{await api('/account/password','POST',{newPassword});setNewPassword('')},'Password changed.')}}>
    <span className="eyebrow">Password</span>
    <label className="field">New password<span className="hint">15–128 characters.</span><input className="input" type="password" minLength={15} maxLength={128} required autoComplete="new-password" value={newPassword} onChange={e=>setNewPassword(e.target.value)}/></label>
    <button className="btn" style={{alignSelf:'flex-start'}} disabled={busy||newPassword.length<15}>Change password</button>
   </form>
   <div className="card tight">
    <span className="eyebrow">Authenticator</span>
    <Pill tone={session.account?.mfaRequired?"good":"idle"}>{session.account?.mfaRequired?"Required":"Not required by the administrator"}</Pill>
    <p className="small">Lost your device? Ask the administrator to reset it.</p>
   </div>
  </div>
 </>;
}
