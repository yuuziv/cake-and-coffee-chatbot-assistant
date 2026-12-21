import type {Identity} from "../../shared/session/contracts";
import { useContext, useRef, useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "react-router";
import { csrf, me, sessionKey } from "../../shared/session/api";
import { parseIdentity } from "../../shared/session/contracts";
import { useSession } from "../../shared/session/sessionContext";
import { ApiError, requestJson } from "../../shared/api/http";
import { CartContext } from "../cart/cartContext";

/** Cookie-changing writes share the existing Cart/session lock; no optimistic identity. */
export function useIdentityAction() {
  const { boundary } = useSession();
  const cart = useContext(CartContext);
  const client = useQueryClient();
  const navigate = useNavigate();
  const loginIdentity=useRef<Identity|null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  async function run(
    action: "login" | "register" | "logout" | "profile",
    body?: object,
  ) {
    if (busy || boundary.locked) return false;
    if(action==="login")loginIdentity.current=null;
    setBusy(true);
    setError(null);
    const signal = new AbortController().signal;
    let release: (() => void) | undefined;
    let logoutConfirmed = false;
    try {
      release = await boundary.enter(signal);
      await client.cancelQueries({ queryKey: sessionKey, exact: true });
      boundary.reset(action !== "profile");
      const token = await csrf(signal);
      await requestJson(
        `/auth/${action}`,
        (input) => {
          if (action === "login" || action === "profile") {
            const identity=parseIdentity(input);
            if(action==="login")loginIdentity.current=identity;
            return identity;
          }
          if (
            action === "register" &&
            (!input ||
              typeof input !== "object" ||
              Object.keys(input).length !== 1 ||
              !("code" in input) ||
              input.code !== "REQUEST_ACCEPTED")
          )
            throw new ApiError("invalid-data");
          return null;
        },
        signal,
        {
          method: action === "profile" ? "PUT" : "POST",
          csrf: token,
          ...(body ? { body } : {}),
          expectedStatus:
            action === "register" ? 202 : action === "logout" ? 204 : 200,
        },
      );
      logoutConfirmed = action === "logout";
      return true;
    } catch (failure) {
      setError(failure);
      return false;
    } finally {
      if (release) {
        try {
          // Reconcile even an ambiguous network result; never retry a credential POST automatically.
          await csrf(signal);
          const identity = await me(signal);
          boundary.confirm(identity);
          client.setQueryData(sessionKey, identity);
          if (action === "logout" && identity === null) logoutConfirmed = true;
        } catch {
          await client.resetQueries({ queryKey: sessionKey, exact: true });
        }
        release();
        void cart?.coordinator.load();
        if (action !== "profile" && typeof BroadcastChannel !== "undefined") {
          const channel = new BroadcastChannel("doancnpm-session");
          channel.postMessage("changed");
          channel.close();
        }
      }
      setBusy(false);
      if (logoutConfirmed) {
        setError(null);
        void navigate("/login", { replace: true });
      }
    }
  }
  return { run, busy, error, loginIdentity };
}
