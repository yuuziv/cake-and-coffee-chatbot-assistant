import { useSyncExternalStore } from "react";
import type { QueryClient } from "@tanstack/react-query";
import { useQueryClient } from "@tanstack/react-query";
import { sessionKey } from "../../shared/session/api";
import type { SessionBoundary } from "../../shared/session/SessionBoundary";
import type { Identity } from "../../shared/session/contracts";
import { useSession } from "../../shared/session/sessionContext";
export const adminUsersKey = ["admin", "identity", "users"] as const;
export function clearAdminUsers(client: QueryClient, scope?: string) {
  const key = scope ? [...adminUsersKey, scope] : adminUsersKey;
  // Cancel captured queries and remove them synchronously; never remove a future scope after an await.
  for (const query of client.getQueryCache().findAll({ queryKey: key })) {
    void client.cancelQueries({ queryKey: query.queryKey, exact: true });
    client.removeQueries({ queryKey: query.queryKey, exact: true });
  }
}
function permitted(identity: Identity | null | undefined) {
  return identity?.status === "ACTIVE" && identity.permissions.includes("IDENTITY_USERS_READ");
}
/** Shared with the always-mounted header entry: an epoch reset is unverified until a NEW Me success. */
class AdminSessionFence {
  private tick = 0;
  private verifiedEpoch: number;
  private listeners = new Set<() => void>();
  private stop: (() => void) | undefined;
  constructor(private boundary: SessionBoundary, private client: QueryClient) {
    const q = client.getQueryState(sessionKey);
    this.verifiedEpoch = q?.status === "success" && q.fetchStatus === "idle" ? boundary.epoch : -1;
  }
  snapshot = () => this.tick;
  private emit = () => { this.tick++; this.listeners.forEach(listener => listener()); };
  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    if (!this.stop) {
      const offEpoch = this.boundary.subscribe(() => { this.verifiedEpoch = -1; clearAdminUsers(this.client); this.emit(); });
      const offCache = this.client.getQueryCache().subscribe(event => {
        if (event.type !== "updated" && event.type !== "removed") return;
        if (event.query.queryKey.length !== 2 || event.query.queryKey[0] !== sessionKey[0] || event.query.queryKey[1] !== sessionKey[1]) return;
        if (event.type === "updated" && event.action.type === "success") this.verifiedEpoch = this.boundary.epoch;
        else if (event.type === "removed" || event.type === "updated" && ["fetch", "error"].includes(event.action.type)) this.verifiedEpoch = -1;
        if (!this.current()) clearAdminUsers(this.client);
        this.emit();
      });
      this.stop = () => { offEpoch(); offCache(); this.stop = undefined; clearAdminUsers(this.client); };
    }
    return () => { this.listeners.delete(listener); if (!this.listeners.size) this.stop?.(); };
  };
  current(owner?: string, epoch?: number, count?: number) {
    const query = this.client.getQueryState<Identity | null>(sessionKey);
    return this.verifiedEpoch === this.boundary.epoch && !this.boundary.locked && query?.status === "success" && query.fetchStatus === "idle" && permitted(query.data) &&
      (owner === undefined || query.data?.id === owner) && (epoch === undefined || this.boundary.epoch === epoch) && (count === undefined || query.dataUpdateCount === count);
  }
}
const fences = new WeakMap<SessionBoundary, AdminSessionFence>();
export function useAdminAccess() {
  const session = useSession(), client = useQueryClient();
  let fence = fences.get(session.boundary);
  if (!fence) { fence = new AdminSessionFence(session.boundary, client); fences.set(session.boundary, fence); }
  useSyncExternalStore(fence.subscribe, fence.snapshot);
  const epoch = session.boundary.epoch;
  const count = client.getQueryState(sessionKey)?.dataUpdateCount ?? 0;
  const owner = session.identity?.id ?? "";
  const grants = [...session.identity?.permissions ?? []].sort().join(",");
  const base = `${owner}/${epoch}/${grants}`;
  const scope = `${base}/${count}`;
  return { session, client, scope, base, allowed: session.status === "success" && !session.busy && permitted(session.identity) && fence.current(owner, epoch, count),
    assertCurrent: () => { if (!fence.current(owner, epoch, count)) throw new DOMException("Session changed", "AbortError"); } };
}
