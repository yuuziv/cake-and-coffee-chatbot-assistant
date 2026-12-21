import { createContext, useContext } from "react";
import type { Anchor, Application, Proposal } from "../news/contentAi";
import type { Block, Document } from "../news/model";

export type EditorBridge = {
  post:string;
  document:Document;
  anchor:Anchor;
  selected:Block|null;
  canAsk:boolean;
  dirty:boolean;
  apply:(proposal:Proposal,action:Application)=>boolean;
  hold:(revision:string|null)=>void;
};
export type Prepared = {proposal:Proposal;document:Document};
export const CopilotContext=createContext<{
  active:boolean;
  show:()=>void;
  register:(editor:EditorBridge)=>()=>void;
  prepared:Prepared|null;
  discard:()=>void;
}|null>(null);
export const useCopilot=()=>useContext(CopilotContext);
