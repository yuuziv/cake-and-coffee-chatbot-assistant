import { useEffect, useState, type ReactNode } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { me, sessionKey } from "./api";
import { SessionContext } from "./sessionContext";
import { SessionBoundary } from "./SessionBoundary";

/** Read-only cookie/session synchronization required by Cart. No auth UI or credential writes. */
export function SessionProvider({ children }: { children: ReactNode }) {
  const client = useQueryClient();
  const [boundary] = useState(() => new SessionBoundary());
  const session = useQuery({
    queryKey: sessionKey,
    queryFn: async ({ signal }) => {
      const epoch = boundary.epoch;
      const identity = await me(signal);
      signal.throwIfAborted();
      if (epoch !== boundary.epoch) throw new DOMException("Session changed", "AbortError");
      boundary.observe(identity?.id ?? null);
      return identity;
    },
    staleTime: 0,
    retry: false,
    refetchOnWindowFocus: false,
  });
  useEffect(() => {
    const clearRequests = boundary.subscribe(() => {
      void client.cancelQueries({ queryKey: ["backoffice"] });
      client.removeQueries({ queryKey: ["backoffice"] });
      void client.cancelQueries({ queryKey: ["mvp"] });
      client.removeQueries({ queryKey: ["mvp"] });
      void client.cancelQueries({ queryKey: ["staff-request-inbox"] });
      client.removeQueries({ queryKey: ["staff-request-inbox"] });
      void client.cancelQueries({ queryKey: ["order-requests"] });
      client.removeQueries({ queryKey: ["order-requests"] });
      if (boundary.owner !== undefined) {
        try {
          for (let i = sessionStorage.length - 1; i >= 0; i--) {
            const key = sessionStorage.key(i);
            if ((key?.startsWith("doancnpm-request:") && key !== `doancnpm-request:${boundary.owner}`) || (key?.startsWith("doancnpm-mvp:") && !key.startsWith(`doancnpm-mvp:${boundary.owner}:`))) sessionStorage.removeItem(key);
          }
        } catch { /* Storage is optional for reads; submission fails closed if unavailable. */ }
      }
    });
    const unbind = boundary.bindIdentity((identity) => client.setQueryData(sessionKey, identity));
    const refresh = () => {
      boundary.reset();
      void client.cancelQueries({ queryKey: sessionKey, exact: true }).then(() => client.invalidateQueries({ queryKey: sessionKey, exact: true }));
    };
    const channel = typeof BroadcastChannel === "undefined" ? null : new BroadcastChannel("doancnpm-session");
    if (channel) channel.onmessage = (event: MessageEvent<unknown>) => { if (event.data === "changed") refresh(); };
    const refreshVisible = () => { if (!document.hidden) refresh(); };
    window.addEventListener("focus", refreshVisible);
    document.addEventListener("visibilitychange", refreshVisible);
    return () => {
      unbind();
      clearRequests();
      channel?.close();
      window.removeEventListener("focus", refreshVisible);
      document.removeEventListener("visibilitychange", refreshVisible);
    };
  }, [boundary, client]);
  return <SessionContext value={{ boundary, identity: session.data, status: session.status, busy: session.isFetching, error: session.error }}>{children}</SessionContext>;
}
