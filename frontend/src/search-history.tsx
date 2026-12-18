import {useEffect,useState} from 'react';
import {api,friendly} from './api';
import {useApp} from './context';

type Policy={retentionDays:number;maxEntries:number};
type Stage={stage:string;outcome:string;durationMs:number};
type DiscoveryAttempt={indexerId?:number|null;indexerName?:string|null;queueMs?:number;query:string;category:number|null;strategy:string;outcome:string;candidates:number;durationMs:number;cacheHit:boolean};
type Search={discovery?:DiscoveryAttempt[];providerId?:string|null;traceId:string;startedAt:number;durationMs:number;userId:string;configurationId:string;videoId:string;mediaType:string;title:string|null;outcome:string;cacheHit:boolean;returnedStreams:number;packDerived:boolean;counts:Record<string,number>;caches:Record<string,Record<string,number>>;stages:Stage[]};
type Page={entries:Search[];nextBefore:number;policy:Policy};
type Timing={count:number;p50Ms:number;p95Ms:number;p99Ms:number};
type Summary={total:number;outcomes:Record<string,number>;cached:Timing;uncached:Timing;policy:Policy};

export function SearchHistory(){
 const {run,busy,ask}=useApp();
 const [page,setPage]=useState<Page|null>(null),[summary,setSummary]=useState<Summary|null>(null);
 const [policy,setPolicy]=useState<Policy>({retentionDays:14,maxEntries:10000});
 const [error,setError]=useState(''),[loading,setLoading]=useState(false);
 async function load(before?:number){
  setLoading(true);
  try{
   const [next,stats]=await Promise.all([api<Page>('/admin/search-history'+(before?'?before='+before:'')),api<Summary>('/admin/search-history/summary')]);
   setPage(next);setSummary(stats);setPolicy(next.policy);setError('');
  }catch(e){setError(friendly(e))}finally{setLoading(false)}
 }
 useEffect(()=>{void load()},[]);
 return <>
  <section className="hero"><div className="hero-text"><h1>Search history</h1><p className="lede">Completed Stremio playback searches, retained across restarts. Visible only to administrators.</p></div></section>
  <div className="row"><button className="btn primary" disabled={loading} onClick={()=>void load()}>Refresh latest</button>
   <button className="btn" disabled={busy} onClick={()=>ask({title:'Clear search history?',body:'This deletes recorded searches, not playback caches.',action:'Clear history',danger:true,run:()=>{void run(async()=>{await api('/admin/search-history/clear','POST',{});await load()},'Search history cleared.')}})}>Clear history</button></div>
  {error&&<div className="callout bad" role="alert">{error}</div>}
  {summary&&<section className="card"><h2>Retained requests: {summary.total}</h2>
   <p>{Object.entries(summary.outcomes).map(([name,count])=>name+': '+count).join(' · ')||'No requests recorded yet.'}</p>
   <div className="table-scroll"><table className="data"><thead><tr><th>Playback cache</th><th>Requests</th><th>Median ms</th><th>p95 ms</th><th>p99 ms</th></tr></thead><tbody>
    {(['cached','uncached'] as const).map(kind=><tr key={kind}><td>{kind==='cached'?'Hit':'Miss'}</td><td>{summary[kind].count}</td><td>{summary[kind].p50Ms.toFixed(1)}</td><td>{summary[kind].p95Ms.toFixed(1)}</td><td>{summary[kind].p99Ms.toFixed(1)}</td></tr>)}
   </tbody></table></div><p className="small">Statistics cover retained history only. A playback-cache miss can still use metadata, indexer or shared torrent caches. Small samples are not reliable tail-latency estimates.</p>
  </section>}
  <section className="card"><h2>Recent searches</h2>
   {!page?.entries.length?<p>No recorded searches in this page.</p>:page.entries.map(search=><details className="trace" key={search.traceId}>
    <summary>{new Date(search.startedAt).toLocaleString()} · {search.providerId||"provider not recorded"} · {search.title||search.videoId} · {search.videoId} · {search.outcome} · {search.durationMs.toFixed(0)} ms · {search.returnedStreams} streams · {search.cacheHit?'cache hit':'cache miss'}{search.packDerived?' · season pack':''}</summary>
    <p className="small">User: {search.userId} · Configuration: {search.configurationId} · Trace: {search.traceId}</p>
    <p>{Object.entries(search.caches).map(([name,counts])=>name+': '+Object.entries(counts).map(([result,count])=>result+' '+count).join(', ')).join(' · ')}</p>
    <p>{Object.entries(search.counts).map(([name,count])=>name+': '+count).join(' · ')}</p>
    <div className="table-scroll"><table className="data"><thead><tr><th>Stage</th><th>Outcome</th><th>Duration ms</th></tr></thead><tbody>{search.stages.map((stage,i)=><tr key={i}><td>{stage.stage}</td><td>{stage.outcome}</td><td>{stage.durationMs.toFixed(1)}</td></tr>)}</tbody></table></div>
    {!!search.discovery?.length&&<div className="table-scroll"><table className="data"><thead><tr><th>Indexer</th><th>Query</th><th>Category</th><th>Strategy</th><th>Outcome</th><th>Candidates</th><th>Evidence</th></tr></thead><tbody>{search.discovery.map((attempt,i)=><tr key={i}><td>{attempt.indexerName??attempt.indexerId??"Aggregate"}</td><td>{attempt.query}</td><td>{attempt.category??'All'}</td><td>{attempt.strategy}</td><td>{attempt.outcome}</td><td>{attempt.candidates}</td><td>{attempt.cacheHit?'Cached discovery':attempt.durationMs.toFixed(0)+' ms; queue '+(attempt.queueMs??0).toFixed(0)+' ms'}</td></tr>)}</tbody></table></div>}
    <p className="small">Stages can overlap or contain other stages; their durations must not be added together. History excludes playback URLs, credentials, filenames and raw exception messages.</p>
   </details>)}
   {!!page?.nextBefore&&<button className="btn" disabled={loading} onClick={()=>void load(page.nextBefore)}>Older searches</button>}
  </section>
  <form className="card" onSubmit={e=>{e.preventDefault();void run(async()=>{await api('/admin/search-history/policy','PUT',policy);await load()},'History retention saved.')}}>
   <h2>History retention</h2><p className="small">Whichever limit is reached first applies. Reducing a limit deletes older history immediately. Stored history details are encrypted.</p>
   <label className="field">Days (1–90)<input className="input" type="number" min={1} max={90} required value={policy.retentionDays} onChange={e=>setPolicy({...policy,retentionDays:Number(e.target.value)})}/></label>
   <label className="field">Maximum requests (100–100,000)<input className="input" type="number" min={100} max={100000} required value={policy.maxEntries} onChange={e=>setPolicy({...policy,maxEntries:Number(e.target.value)})}/></label>
   <button className="btn primary" disabled={busy}>Save retention</button>
  </form>
 </>;
}
