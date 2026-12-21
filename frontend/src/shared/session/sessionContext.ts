import { createContext, useContext } from "react";
import type { SessionBoundary } from "./SessionBoundary";
import type { Identity } from "./contracts";
export type SessionState = {
  boundary: SessionBoundary;
  identity: Identity | null | undefined;
  status: "pending" | "error" | "success";
  busy: boolean;
  error: unknown;
};
export const SessionContext = createContext<SessionState | null>(null);
export function useSession() {
  const session = useContext(SessionContext);
  if (!session) throw new Error("Session provider missing");
  return session;
}
