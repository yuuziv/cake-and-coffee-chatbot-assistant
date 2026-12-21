import { useEffect, useRef, useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { csrf, me, sessionKey } from "../../shared/session/api";
import { useSession } from "../../shared/session/sessionContext";
import { useCart } from "../cart/cartContext";
import { postRecovery, recoveryFailure, type RecoveryAction } from "./recoveryApi";

type RecoveryTask = { controller: AbortController; epoch: number; ownReset: boolean };

/** Local-only credential action: no mutation cache, credential retries or optimistic login. */
export function useRecoveryAction() {
  const { boundary } = useSession();
  const { coordinator } = useCart();
  const client = useQueryClient();
  const mounted = useRef(false);
  const running = useRef(false);
  const active = useRef<RecoveryTask | null>(null);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState("");
  const [done, setDone] = useState(false);
  const [attempted, setAttempted] = useState(false);
  useEffect(() => {
    mounted.current = true;
    const off = boundary.subscribe(() => {
      const task = active.current;
      if (task && !task.ownReset && task.epoch !== boundary.epoch) task.controller.abort();
    });
    return () => { mounted.current = false; active.current?.controller.abort(); off(); };
  }, [boundary]);
  async function reconcileSession(task: RecoveryTask, signal: AbortSignal) {
    if (task.epoch !== boundary.epoch) throw new DOMException("Session changed", "AbortError");
    await csrf(signal);
    const identity = await me(signal);
    if (task.epoch !== boundary.epoch) throw new DOMException("Session changed", "AbortError");
    task.ownReset = true; boundary.confirm(identity); task.epoch = boundary.epoch; task.ownReset = false;
    client.setQueryData(sessionKey, identity);
  }
  async function run(action: RecoveryAction, body: object, clearSecrets: () => void) {
    if (running.current || boundary.locked) return;
    running.current = true; setBusy(true); setMessage("");
    const confirm = action.endsWith("/confirm");
    const task = { controller: new AbortController(), epoch: boundary.epoch, ownReset: false };
    active.current = task;
    let release: (() => void) | undefined, dispatched = false, completed = false;
    let result = "";
    const current = () => mounted.current && !task.controller.signal.aborted && task.epoch === boundary.epoch;
    try {
      release = await boundary.enter(task.controller.signal);
      if (!current()) throw new DOMException("Session changed", "AbortError");
      if (confirm) {
        await client.cancelQueries({ queryKey: sessionKey, exact: true });
        if (!current()) throw new DOMException("Session changed", "AbortError");
        task.ownReset = true; boundary.reset(); task.epoch = boundary.epoch; task.ownReset = false;
        // Hide the former identity while a one-use credential can revoke its sessions.
        client.setQueryData(sessionKey, null);
      }
      const protection = await csrf(task.controller.signal);
      if (!current()) throw new DOMException("Session changed", "AbortError");
      dispatched = true;
      clearSecrets();
      if (mounted.current && confirm) setAttempted(true);
      await postRecovery(action, body, protection, task.controller.signal);
      if (!current()) throw new DOMException("Session changed", "AbortError");
      completed = true;
    } catch (error) {
      if (task.controller.signal.aborted) { clearSecrets(); if (confirm && mounted.current) setAttempted(true); }
      result = task.controller.signal.aborted
        ? "Phiên hoặc trang đã thay đổi. Kết quả thao tác chưa được xác nhận; không tự gửi lại. Hãy kiểm tra phiên và yêu cầu liên kết mới nếu cần."
        : recoveryFailure(error, dispatched, confirm);
    } finally {
      if (release) {
        if (confirm) {
          // Reconcile even after navigation/ambiguous POST, without reusing the aborted credential signal.
          const reconcile = new AbortController();
          try {
            await reconcileSession(task, reconcile.signal);
          } catch {
            // Do not retain an old authenticated snapshot when server reconciliation is unavailable.
            if (task.epoch === boundary.epoch) client.setQueryData(sessionKey, null);
            void client.invalidateQueries({ queryKey: sessionKey, exact: true });
          }
        }
        active.current = null;
        release();
        if (confirm) {
          void coordinator.load();
          if (typeof BroadcastChannel !== "undefined") {
            const channel = new BroadcastChannel("doancnpm-session"); channel.postMessage("changed"); channel.close();
          }
        }
      }
      active.current = null; running.current = false;
      if (mounted.current) {
        if (task.controller.signal.aborted || task.epoch !== boundary.epoch) {
          setDone(false); setMessage("Phiên hoặc trang đã thay đổi. Kết quả thao tác chưa được xác nhận; không tự gửi lại. Hãy kiểm tra phiên và yêu cầu liên kết mới nếu cần.");
        } else { setDone(completed); setMessage(result); }
        setBusy(false);
      }
    }
  }
  return { run, busy, message, done, attempted };
}
