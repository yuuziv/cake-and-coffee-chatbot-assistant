import { createContext, useContext } from "react";
type Scope = { key: string; assertCurrent: () => void; denied: (status: number) => void };
export const AdminScope = createContext<Scope | null>(null);
export function useAdminScope() { const value = useContext(AdminScope); if (!value) throw new Error("Admin scope missing"); return value; }
