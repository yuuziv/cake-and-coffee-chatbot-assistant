import { useSyncExternalStore } from "react";
import { useQueryClient, type QueryClient } from "@tanstack/react-query";
import { sessionKey } from "../../shared/session/api";
import type { Identity } from "../../shared/session/contracts";
import type { SessionBoundary } from "../../shared/session/SessionBoundary";
import { useSession } from "../../shared/session/sessionContext";
import { staffGroups } from "./capabilities";
// No Staff identity cache: observe the shared Me query. Boundary resets require a new Me success.
class StaffSessionFence {
  private tick = 0;
  private verifiedEpoch: number;
  private listeners = new Set<() => void>();
  private stop: (() => void) | undefined;
  constructor(private boundary: SessionBoundary, private client: QueryClient) {
    const state = client.getQueryState(sessionKey);
    this.verifiedEpoch = state?.status === "success" && state.fetchStatus === "idle" ? boundary.epoch : -1;
  }
  snapshot = () => this.tick;
  private emit = () => { this.tick++; this.listeners.forEach(listener => listener()); };
  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    if (!this.stop) {
      const offEpoch = this.boundary.subscribe(() => { this.verifiedEpoch = -1; this.emit(); });
      const offQuery = this.client.getQueryCache().subscribe(event => {
        if (event.query.queryKey.length !== 2 || event.query.queryKey[0] !== sessionKey[0] || event.query.queryKey[1] !== sessionKey[1]) return;
        if (event.type === "updated" && event.action.type === "success") this.verifiedEpoch = this.boundary.epoch;
        else if (event.type === "removed" || event.type === "updated" && ["fetch", "error"].includes(event.action.type)) this.verifiedEpoch = -1;
        else return;
        this.emit();
      });
      this.stop = () => { offEpoch(); offQuery(); this.stop = undefined; };
    }
    return () => { this.listeners.delete(listener); if (!this.listeners.size) this.stop?.(); };
  };
  current() {
    const state = this.client.getQueryState<Identity | null>(sessionKey);
    return this.verifiedEpoch === this.boundary.epoch && !this.boundary.locked && state?.status === "success" && state.fetchStatus === "idle" && staffGroups(state.data).length > 0;
  }
}
const fences = new WeakMap<SessionBoundary, StaffSessionFence>();
export function useStaffAccess() {
  const session = useSession(), client = useQueryClient();
  let fence = fences.get(session.boundary);
  if (!fence) { fence = new StaffSessionFence(session.boundary, client); fences.set(session.boundary, fence); }
  useSyncExternalStore(fence.subscribe, fence.snapshot);
  return { session, client, allowed: session.status === "success" && !session.busy && staffGroups(session.identity).length > 0 && fence.current() };
}
