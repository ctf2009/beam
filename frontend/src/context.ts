import{createContext,useContext}from'react';
import type{Session}from'./api';
import type{Confirm}from'./ui';

export type Run=(fn:()=>Promise<void>,success?:string)=>Promise<boolean>;
export type AppCtx={session:Session;busy:boolean;version:number;run:Run;toast:(text:string,kind?:'ok'|'error')=>void;ask:(c:Confirm)=>void;reload:()=>Promise<void>;signOut:()=>void};
export const AppContext=createContext<AppCtx|null>(null);
export function useApp(){const c=useContext(AppContext);if(!c)throw new Error('No app context');return c}
