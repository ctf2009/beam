export type Session={stage:string;authenticated:boolean;account?:{id:string;username:string;role:string;mfaRequired:boolean};csrf?:{headerName:string;token:string};security?:{insecureHttp:boolean}};
export type Config={id:string;name:string;provider:string;maxFileSizeBytes:number|null;excludedSources:string[];excludedResolutions:string[];maxStreamsPerResolution:number;fastResults:boolean;targetStreams:number;connectionStatus:string;checkedAt?:number|null};
export type Provider={id:string;name:string};
export type User={id:string;username:string;mfa_enabled:number;change_password:number};
export type CachePolicy={maxSizeMb:number;maxEntries:number;ttlSeconds:number;movieTtlSeconds:number;retrySeconds:number};
export type CacheUsage={titles:number;episodes:number;entries:number;payloadBytes:number;retryRecords:number;databaseBytes:number;reusableDatabaseBytes:number};
export type CacheInventory={caches:{id:string;name:string;storedRows:number;expiredRows:number|null;payloadBytes:number|null}[];premiumizeLinkTtlSeconds:number;providerLinkTtlSeconds:Record<string,number>};
export type ProwlarrSettings={baseUrl:string;credentialConfigured:boolean;enabled:boolean;mode:'GENERIC'|'STRUCTURED'};
export type Links={manifestUrl:string;installUrl?:string;lanManifestUrl?:string};

export const SOURCES=['CAM','TELESYNC','TELECINE','SCREENER','WORKPRINT','TV','WEB','DISC','UNKNOWN'];
export const LOW_QUALITY_SOURCES=SOURCES.slice(0,5);
export const RESOLUTIONS=['2160p','1080p','720p','480p','UNKNOWN'];

let csrf='';
export function setCsrf(token:string){csrf=token}

export class ApiError extends Error{constructor(public code:string){super(code)}}

export async function api<T=any>(path:string,method='GET',body?:unknown):Promise<T>{
 const response=await fetch('/api'+path,{method,credentials:'same-origin',headers:{'Content-Type':'application/json',...(method!=='GET'?{'X-CSRF-TOKEN':csrf}:{})},...(body!==undefined?{body:JSON.stringify(body)}:{})});
 const data=response.status===204?null:await response.json().catch(()=>null);
 if(!response.ok)throw new ApiError(data?.code||'REQUEST_FAILED');
 return data as T;
}

export async function loadSession():Promise<Session>{
 const state=await api<Session>('/auth/session');setCsrf(state.csrf?.token||'');return state;
}

const messages:Record<string,string>={
 INVALID_CREDENTIALS:'That username and password don’t match.',
 MFA_CODE_INVALID:'That code didn’t work. Use the newest code from your authenticator.',
 TOO_MANY_ATTEMPTS:'Too many attempts. Wait a few minutes, then try again.',
 RATE_LIMITED:'Slow down a moment — too many requests. Try again shortly.',
 SESSION_EXPIRED:'Your session ended. Please sign in again.',
 AUTHENTICATION_REQUIRED:'Please sign in again.',
 REAUTHENTICATION_REQUIRED:'Confirm it’s you to continue.',
 INVALID_PROVIDER_KEY:'Enter the provider API key. It’s needed for a new configuration or when changing provider.',
 INVALID_CONFIGURATION:'Some settings are out of range. Check the name, size limit and streams per resolution.',
 CONFIGURATION_CHANGED:'This configuration changed while checking. Try again.',
 INVALID_USERNAME:'Usernames are 3–32 characters: letters, numbers, dots, dashes or underscores.',
 INVALID_PROWLARR_URL:'That Prowlarr address isn’t valid. Include http:// or https:// and the port.',
 INVALID_PROWLARR_KEY:'That Prowlarr API key isn’t valid.',
 PROWLARR_KEY_REQUIRED:'Enter the Prowlarr API key.',
 INVALID_HISTORY_POLICY:'Choose 1 to 90 days and 100 to 100,000 history entries.',
 INVALID_CACHE_POLICY:'One of the cache limits is out of range.',
 UNKNOWN_CACHE:'That cache no longer exists. Reload and try again.',
 ORIGIN_DENIED:'beam blocked a request from an unexpected origin. Reload the page and try again.',
 ACCESS_DENIED:'You don’t have access to that.',
 NOT_FOUND:'That item no longer exists. It may have been deleted.',
 STEP_NOT_ALLOWED:'That step isn’t available right now. Reload and try again.',
 SERVICE_UNAVAILABLE:'beam couldn’t reach a service it needs. Try again shortly.',
 INVALID_REQUEST:'Something in that form isn’t valid. Check it and try again.',
 REQUEST_FAILED:'Something went wrong. Try again.'
};
export function friendly(error:unknown):string{
 const code=error instanceof Error?error.message:String(error);
 return messages[code]||`Something went wrong (${code}).`;
}

export type StatusTone='good'|'warn'|'bad'|'idle';
export function connectionLabel(status:string,premium?:boolean):{label:string;tone:StatusTone}{
 switch(status){
  case 'CONNECTED':return{label:premium===false?'Connected · premium inactive':'Connected',tone:premium===false?'warn':'good'};
  case 'UNTESTED':return{label:'Not checked yet',tone:'idle'};
  case 'INVALID_CREDENTIALS':return{label:'Key rejected',tone:'bad'};
  case 'RATE_LIMITED':return{label:'Rate limited',tone:'warn'};
  case 'TIMEOUT':return{label:'Timed out',tone:'warn'};
  case 'UNAVAILABLE':return{label:'Provider unreachable',tone:'warn'};
  default:return{label:status.replace(/_/g,' ').toLowerCase(),tone:'warn'};
 }
}

export function ago(at?:number|null):string{
 if(!at)return'';
 const ms=at<1e12?at*1000:at;const s=Math.max(0,Math.round((Date.now()-ms)/1000));
 if(s<60)return'just now';const m=Math.round(s/60);if(m<60)return`${m} min ago`;
 const h=Math.round(m/60);if(h<48)return`${h} h ago`;return`${Math.round(h/24)} days ago`;
}

export function duration(seconds:number):string{
 if(seconds%86400===0)return`${seconds/86400} day${seconds===86400?'':'s'}`;
 if(seconds%3600===0)return`${seconds/3600} hour${seconds===3600?'':'s'}`;
 if(seconds%60===0)return`${seconds/60} min`;
 return`${seconds} s`;
}

export function maskUrl(url:string):string{
 return url.replace(/\/addon\/([^/]+)\/([^/]+)\//,(_m,_k,cfg:string)=>`/addon/••••••••/${cfg.slice(0,4)}••••/`);
}

export async function copyText(value:string):Promise<boolean>{
 try{
  if(window.isSecureContext&&navigator.clipboard){await navigator.clipboard.writeText(value);return true}
  const field=document.createElement('textarea');field.value=value;field.readOnly=true;
  field.style.position='fixed';field.style.left='-9999px';document.body.appendChild(field);
  try{field.select();if(!document.execCommand('copy'))throw new Error('Clipboard unavailable')}finally{field.remove()}
  return true;
 }catch{return false}
}
