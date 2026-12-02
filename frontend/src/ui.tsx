import React,{useEffect,useRef,useState} from 'react';
import type{StatusTone} from './api';

let wispSeq=0;
export function Wisps({full=false}:{full?:boolean}){
 const id=useRef('w'+(++wispSeq)).current;
 const a='M-60 430 C 280 280, 540 560, 880 350 S 1300 170, 1500 250';
 const b='M-60 190 C 240 110, 610 300, 920 170 S 1260 70, 1500 120';
 const c='M-60 520 C 360 470, 700 600, 1040 470 S 1380 420, 1500 440';
 return <svg className={'wisps'+(full?' full':'')} aria-hidden="true" viewBox="0 0 1440 640" preserveAspectRatio="none">
  <defs>
   <linearGradient id={id+'a'} x1="0" y1="0" x2="1" y2="0"><stop offset="0" stopColor="#00e5ff" stopOpacity="0"/><stop offset=".45" stopColor="#00e5ff"/><stop offset="1" stopColor="#8b5cff" stopOpacity=".2"/></linearGradient>
   <linearGradient id={id+'b'} x1="0" y1="0" x2="1" y2="0"><stop offset="0" stopColor="#8b5cff" stopOpacity=".1"/><stop offset=".6" stopColor="#ff2bd6"/><stop offset="1" stopColor="#00e5ff" stopOpacity="0"/></linearGradient>
  </defs>
  <g className="glow">
   <path d={a} fill="none" stroke={`url(#${id}a)`} strokeWidth="10"/>
   <path d={b} fill="none" stroke={`url(#${id}b)`} strokeWidth="8"/>
  </g>
  <path className="wisp" d={a} fill="none" stroke={`url(#${id}a)`} strokeWidth="2.2" strokeLinecap="round"/>
  <path d={a} fill="none" stroke={`url(#${id}a)`} strokeWidth="1" opacity=".35"/>
  <path className="wisp slow" d={b} fill="none" stroke={`url(#${id}b)`} strokeWidth="1.6" strokeLinecap="round"/>
  <path d={c} fill="none" stroke={`url(#${id}b)`} strokeWidth="1" opacity=".4"/>
 </svg>;
}

export function Wordmark({large=false,href}:{large?:boolean;href?:string}){
 const inner=<><span className="mark"><svg aria-hidden="true" width="16" height="16" viewBox="0 0 16 16"><path d="M2 12 L14 4" stroke="#00e5ff" strokeWidth="2.4" strokeLinecap="round"/></svg></span><span className="word">beam</span></>;
 return href?<a className={'wordmark'+(large?' lg':'')} href={href}>{inner}</a>:<span className={'wordmark'+(large?' lg':'')}>{inner}</span>;
}

type IconName='plus'|'copy'|'eye'|'eyeOff'|'more'|'warn'|'back'|'check'|'refresh'|'info';
export function Icon({name,size=16}:{name:IconName;size?:number}){
 const p={width:size,height:size,viewBox:'0 0 24 24',fill:'none',stroke:'currentColor',strokeWidth:1.9,strokeLinecap:'round' as const,strokeLinejoin:'round' as const,'aria-hidden':true};
 switch(name){
  case 'plus':return <svg {...p}><path d="M12 5v14M5 12h14"/></svg>;
  case 'copy':return <svg {...p}><rect x="9" y="9" width="12" height="12" rx="2"/><path d="M5 15V5a2 2 0 0 1 2-2h10"/></svg>;
  case 'eye':return <svg {...p}><path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12z"/><circle cx="12" cy="12" r="3"/></svg>;
  case 'eyeOff':return <svg {...p}><path d="M3 3l18 18M10.6 5.1A10 10 0 0 1 12 5c6.5 0 10 7 10 7a17 17 0 0 1-3.2 4.1M6.6 6.6C3.8 8.4 2 12 2 12s3.5 7 10 7a9.6 9.6 0 0 0 5.4-1.6"/><path d="M9.9 9.9a3 3 0 0 0 4.2 4.2"/></svg>;
  case 'more':return <svg {...p} fill="currentColor" stroke="none"><circle cx="5" cy="12" r="1.8"/><circle cx="12" cy="12" r="1.8"/><circle cx="19" cy="12" r="1.8"/></svg>;
  case 'warn':return <svg {...p}><path d="M12 3 2 20h20L12 3z"/><path d="M12 10v4M12 17v.5"/></svg>;
  case 'back':return <svg {...p}><path d="M15 18l-6-6 6-6"/></svg>;
  case 'check':return <svg {...p}><path d="M5 12.5l4.5 4.5L19 7"/></svg>;
  case 'refresh':return <svg {...p}><path d="M20 11a8 8 0 1 0-2.3 5.7"/><path d="M20 4v7h-7"/></svg>;
  case 'info':return <svg {...p}><circle cx="12" cy="12" r="9"/><path d="M12 11v5M12 8v.5"/></svg>;
 }
}

export function Pill({tone,children}:{tone:StatusTone;children:React.ReactNode}){
 return <span className={'pill '+tone}><span className="dot"/>{children}</span>;
}

export function Modal({open,onClose,labelledBy,children}:{open:boolean;onClose:()=>void;labelledBy:string;children:React.ReactNode}){
 const ref=useRef<HTMLDialogElement>(null);
 useEffect(()=>{const d=ref.current;if(!d)return;if(open&&!d.open)d.showModal();if(!open&&d.open)d.close()},[open]);
 return <dialog ref={ref} className="modal" aria-labelledby={labelledBy} onClose={onClose} onCancel={e=>{e.preventDefault();onClose()}}>
  {open&&<div className="modal-body">{children}</div>}
 </dialog>;
}

export type Confirm={title:string;body:string;action:string;danger?:boolean;run:()=>Promise<void>|void};
export function ConfirmDialog({confirm,busy,onClose}:{confirm:Confirm|null;busy:boolean;onClose:()=>void}){
 return <Modal open={!!confirm} onClose={onClose} labelledBy="confirm-title">
  {confirm&&<>
   <h2 id="confirm-title">{confirm.title}</h2>
   <p className="sub">{confirm.body}</p>
   <div className="row end">
    <button type="button" className="btn" onClick={onClose}>Cancel</button>
    <button type="button" className={'btn '+(confirm.danger?'danger':'primary')} disabled={busy} autoFocus onClick={async()=>{const run=confirm.run;onClose();await run()}}>{confirm.action}</button>
   </div>
  </>}
 </Modal>;
}

export function Menu({label,items}:{label:string;items:{label:string;danger?:boolean;onSelect:()=>void;disabled?:boolean}[]}){
 const[open,setOpen]=useState(false);const ref=useRef<HTMLDivElement>(null);
 useEffect(()=>{
  if(!open)return;
  const close=(e:MouseEvent|KeyboardEvent)=>{if(e instanceof KeyboardEvent?e.key==='Escape':!ref.current?.contains(e.target as Node))setOpen(false)};
  document.addEventListener('mousedown',close);document.addEventListener('keydown',close);
  return()=>{document.removeEventListener('mousedown',close);document.removeEventListener('keydown',close)};
 },[open]);
 return <div className="menu" ref={ref}>
  <button type="button" className="btn icon" aria-label={label} aria-haspopup="menu" aria-expanded={open} onClick={()=>setOpen(!open)}><Icon name="more" size={18}/></button>
  {open&&<div className="menu-list" role="menu">{items.map(i=><button key={i.label} type="button" role="menuitem" className={i.danger?'danger':''} disabled={i.disabled} onClick={()=>{setOpen(false);i.onSelect()}}>{i.label}</button>)}</div>}
 </div>;
}

export type Toast={id:number;text:string;kind:'ok'|'error'};
export function Toasts({toasts,dismiss}:{toasts:Toast[];dismiss:(id:number)=>void}){
 return <div className="toasts" aria-live="polite">
  {toasts.map(t=><div key={t.id} className={'toast'+(t.kind==='error'?' error':'')} role={t.kind==='error'?'alert':'status'}>
   <span>{t.text}</span><button type="button" aria-label="Dismiss" onClick={()=>dismiss(t.id)}>×</button>
  </div>)}
 </div>;
}

export function useHashRoute():[string,(r:string)=>void]{
 const read=()=>window.location.hash.replace(/^#\/?/,'');
 const[route,setRoute]=useState(read);
 useEffect(()=>{const on=()=>{setRoute(read());window.scrollTo(0,0)};window.addEventListener('hashchange',on);return()=>window.removeEventListener('hashchange',on)},[]);
 return[route,(r:string)=>{window.location.hash='/'+r}];
}
