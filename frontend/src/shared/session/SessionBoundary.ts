import { ApiError } from "../api/http";
import type { Identity } from "./contracts";

/** In-memory boundary shared by credential and Cart writes; never holds cookies/tokens. */
export class SessionBoundary {
  cartCoordinationAvailable() {
    return typeof navigator !== "undefined" && !!navigator.locks;
  }
  epoch = 0;
  locked = false;
  owner: string | null | undefined;
  private identityListener: ((identity: Identity | null) => void) | undefined;
  bindIdentity(listener: (identity: Identity | null) => void) {
    this.identityListener = listener;
    return () => {
      this.identityListener = undefined;
    };
  }
  confirm(identity: Identity | null) {
    this.observe(identity?.id ?? null);
    this.identityListener?.(identity);
  }
  private listeners = new Set<(hard: boolean) => void>();
  subscribe = (listener: (hard: boolean) => void) => {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  };
  reset(hard = true) {
    this.epoch++;
    this.listeners.forEach((listener) => listener(hard));
  }
  observe(owner: string | null) {
    if (owner !== this.owner) {
      this.owner = owner;
      this.reset();
    }
  }
  /** Shared Cart fence; Checkout holds this namespace exclusively until its result is known.
   * Fail immediately rather than waiting while an auth/session gate might be held.
   * Logout and receipt reads do not acquire this fence.
   */
  async enterCartWrite(signal: AbortSignal) {
    if (!this.cartCoordinationAvailable())
      throw new ApiError("http", 409, "BROWSER_COORDINATION_UNAVAILABLE");
    let unlock: (() => void) | undefined;
    try {
      await new Promise<void>((resolve, reject) => {
        void navigator.locks
          .request(
            "doancnpm-checkout-command",
            { mode: "shared", ifAvailable: true },
            (lock) => {
              if (!lock) {
                reject(new ApiError("http", 409, "CHECKOUT_UNRESOLVED"));
                return;
              }
              if (signal.aborted) {
                reject(signal.reason);
                return;
              }
              return new Promise<void>((release) => {
                unlock = release;
                resolve();
              });
            },
          )
          .catch(reject);
      });
      signal.throwIfAborted();
      return unlock!;
    } catch (error) {
      unlock?.();
      throw error;
    }
  }
  async enter(signal?: AbortSignal) {
    if (this.locked) throw new ApiError("http", 409, "CONFLICT");
    this.locked = true;
    let unlock: (() => void) | undefined;
    try {
      // Same-origin tabs serialize cookie-changing auth with Cart writes where Web Locks is supported.
      if (typeof navigator !== "undefined" && navigator.locks)
        await new Promise<void>((resolve, reject) => {
          const waitDeadline = AbortSignal.timeout(15_000);
          void navigator.locks
            .request(
              "doancnpm-session-write",
              {
                signal: signal
                  ? AbortSignal.any([signal, waitDeadline])
                  : waitDeadline,
              },
              () =>
                new Promise<void>((release) => {
                  unlock = release;
                  resolve();
                }),
            )
            .catch(reject);
        });
      signal?.throwIfAborted();
      return () => {
        unlock?.();
        this.locked = false;
      };
    } catch (error) {
      unlock?.();
      this.locked = false;
      throw error;
    }
  }
}
