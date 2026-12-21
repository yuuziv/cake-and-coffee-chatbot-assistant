import { useSyncExternalStore } from "react";
import type { QueryClient } from "@tanstack/react-query";
import { useQueryClient } from "@tanstack/react-query";
import { sessionKey } from "../../shared/session/api";
import type { SessionBoundary } from "../../shared/session/SessionBoundary";
import type { Identity } from "../../shared/session/contracts";
import { auditPermissions, type AuditDomain } from "./contracts";
import { useSession } from "../../shared/session/sessionContext";
export const auditKey = ["admin", "audit"] as const;
export function clearAudit(client: QueryClient, scope?: string) {
  const key = scope ? [...auditKey, scope] : auditKey;
  // Cancel captured queries and remove them synchronously; never remove a future scope after an await.
  for (const query of client.getQueryCache().findAll({ queryKey: key })) {
    void client.cancelQueries({ queryKey: query.queryKey, exact: true });
    client.removeQueries({ queryKey: query.queryKey, exact: true });
  }
}
function permitted(identity: Identity | null | undefined, domain?: AuditDomain) {
  return identity?.status === "ACTIVE" && (domain ? identity.permissions.includes(auditPermissions[domain]) : Object.values(auditPermissions).some(p => identity.permissions.includes(p)));
}
/** Shared with the always-mounted header entry: an epoch reset is unverified until a NEW Me success. */
class AuditSessionFence {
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
      const offEpoch = this.boundary.subscribe(() => { this.verifiedEpoch = -1; clearAudit(this.client); this.emit(); });
      const offCache = this.client.getQueryCache().subscribe(event => {
        if (event.type !== "updated" && event.type !== "removed") return;
        if (event.query.queryKey.length !== 2 || event.query.queryKey[0] !== sessionKey[0] || event.query.queryKey[1] !== sessionKey[1]) return;
        if (event.type === "updated" && event.action.type === "success") this.verifiedEpoch = this.boundary.epoch;
        else if (event.type === "removed" || event.type === "updated" && ["fetch", "error"].includes(event.action.type)) this.verifiedEpoch = -1;
        if (!this.current()) clearAudit(this.client);
        this.emit();
      });
      this.stop = () => { offEpoch(); offCache(); this.stop = undefined; clearAudit(this.client); };
    }
    return () => { this.listeners.delete(listener); if (!this.listeners.size) this.stop?.(); };
  };
  current(owner?: string, epoch?: number, count?: number, domain?: AuditDomain) {
    const query = this.client.getQueryState<Identity | null>(sessionKey);
    return this.verifiedEpoch === this.boundary.epoch && !this.boundary.locked && query?.status === "success" && query.fetchStatus === "idle" && permitted(query.data, domain) &&
      (owner === undefined || query.data?.id === owner) && (epoch === undefined || this.boundary.epoch === epoch) && (count === undefined || query.dataUpdateCount === count);
  }
}
const fences = new WeakMap<SessionBoundary, AuditSessionFence>();
export function useAuditAccess() {
  const session = useSession(), client = useQueryClient();
  let fence = fences.get(session.boundary);
  if (!fence) { fence = new AuditSessionFence(session.boundary, client); fences.set(session.boundary, fence); }
  useSyncExternalStore(fence.subscribe, fence.snapshot);
  const epoch = session.boundary.epoch;
  const count = client.getQueryState(sessionKey)?.dataUpdateCount ?? 0;
  const owner = session.identity?.id ?? "";
  const grants = [...session.identity?.permissions ?? []].sort().join(",");
  const base = `${owner}/${epoch}/${grants}`;
  const scope = `${base}/${count}`;
  const domains = (["SYSTEM", "BUSINESS"] as const).filter(d => session.status === "success" && !session.busy && permitted(session.identity,d) && fence.current(owner,epoch,count,d));
  return { session, client, scope, base, domains,
    assertCurrent: (domain: AuditDomain) => { if (!fence.current(owner,epoch,count,domain)) throw new DOMException("Session changed", "AbortError"); } };
}
