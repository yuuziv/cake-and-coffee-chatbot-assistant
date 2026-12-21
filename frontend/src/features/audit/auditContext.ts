import { createContext, useContext } from "react";
import type { AuditDomain } from "./contracts";
type Scope = { key: string; domains: AuditDomain[]; assertCurrent: (domain: AuditDomain) => void };
export const AuditScope = createContext<Scope | null>(null);
export function useAuditScope() { const value=useContext(AuditScope); if(!value) throw new Error("Audit scope missing"); return value; }
