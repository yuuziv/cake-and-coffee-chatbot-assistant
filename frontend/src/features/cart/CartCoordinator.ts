import { ApiError } from "../../shared/api/http";
import { me } from "../../shared/session/api";
import type { SessionBoundary } from "../../shared/session/SessionBoundary";
import { readCart, writeCart, type CartCommand } from "./api";
import type { Cart } from "./contracts";

export type CartState = {
  cart: Cart | undefined;
  busy: boolean;
  error: unknown;
  uncertain: boolean;
  notice: string;
};
const initial = (): CartState => ({
  cart: undefined,
  busy: false,
  error: null,
  uncertain: false,
  notice: "",
});

/** One journal entry per logical write, memory only. A lost response never creates a new key. */
export class CartCoordinator {
  private state = initial();
  private listeners = new Set<() => void>();
  private controller: AbortController | undefined;
  private journal: CartCommand | undefined;
  private sequence = 0;
  private changed: (() => void) | undefined;
  bindChange(handler: () => void) {
    this.changed = handler;
    return () => {
      this.changed = undefined;
    };
  }
  constructor(private boundary: SessionBoundary) {}
  snapshot = () => this.state;
  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  };
  private publish(update: Partial<CartState>) {
    this.state = { ...this.state, ...update };
    this.listeners.forEach((listener) => listener());
  }
  reset = (hard = true) => {
    ++this.sequence;
    this.controller?.abort();
    if (hard) this.journal = undefined;
    this.state = {
      ...initial(),
      uncertain: !!this.journal,
      error: this.journal ? new ApiError("network") : null,
    };
    this.listeners.forEach((listener) => listener());
  };
  private async verify(signal: AbortSignal, epoch: number) {
    const identity = await me(signal);
    signal.throwIfAborted();
    this.boundary.confirm(identity);
    if ((identity?.id ?? null) !== this.boundary.owner) {
      this.boundary.observe(identity?.id ?? null);
      throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
    }
    if (epoch !== this.boundary.epoch)
      throw new DOMException("Session changed", "AbortError");
  }
  reloadAfterSubmission() {
    this.changed?.();
    return this.load();
  }
  async load() {
    if (this.state.busy || this.boundary.locked) return;
    const sequence = ++this.sequence,
      epoch = this.boundary.epoch;
    this.controller?.abort();
    const controller = (this.controller = new AbortController());
    this.publish({
      cart: undefined,
      error: this.journal ? this.state.error : null,
    });
    try {
      await this.verify(controller.signal, epoch);
      const cart = await readCart(controller.signal);
      await this.verify(controller.signal, epoch);
      if (sequence === this.sequence) this.publish({ cart });
    } catch (error) {
      if (!controller.signal.aborted && sequence === this.sequence)
        this.publish({ error });
    }
  }
  async mutate(command?: Omit<CartCommand, "key">) {
    if (!this.boundary.cartCoordinationAvailable()) {
      this.publish({
        error: new ApiError("http", 409, "BROWSER_COORDINATION_UNAVAILABLE"),
      });
      return false;
    }
    if (this.state.busy) return false;
    if (this.journal && command) return false;
    const cartId=this.state.cart?.cartId;
    const frozen =
      this.journal ??
      (command
        ? { ...structuredClone(command), key: crypto.randomUUID(),
            ...(cartId&&command.path==="/cart/items"&&command.method==="POST"?{body:{...command.body,expectedCartId:cartId}}:{}) }
        : undefined);
    if (!frozen) return false;
    const waiting = (this.controller = new AbortController());
    const epoch = this.boundary.epoch,
      sequence = ++this.sequence;
    this.publish({ busy: true });
    let release: () => void;
    let releaseCart: (() => void) | undefined;
    try {
      releaseCart = await this.boundary.enterCartWrite(waiting.signal);
      release = await this.boundary.enter(waiting.signal);
    } catch (error) {
      releaseCart?.();
      if (sequence === this.sequence) this.publish({ error, busy: false });
      else if (!this.boundary.locked) void this.load();
      return false;
    }
    try {
      if (waiting.signal.aborted || epoch !== this.boundary.epoch) return false;
      this.controller = undefined;
      return await this.perform(frozen);
    } finally {
      release();
      releaseCart?.();
      if (!this.state.cart && !this.state.error && !this.journal)
        void this.load();
    }
  }
  private async perform(command: CartCommand) {
    this.controller?.abort();
    const controller = (this.controller = new AbortController());
    const signal = controller.signal;
    const epoch = this.boundary.epoch,
      sequence = ++this.sequence;
    this.publish({ busy: true, error: null, notice: "" });
    let sent = false;
    try {
      await this.verify(signal, epoch);
      this.journal = command;
      sent = true;
      await writeCart(command, signal);
      signal.throwIfAborted();
      // Confirmed write is never re-submitted merely because this fresh read fails.
      this.journal = undefined;
      this.changed?.();
      this.publish({
        uncertain: false,
        cart: undefined,
        notice: "Giỏ hàng đã được cập nhật trên máy chủ.",
      });
      const cart = await readCart(signal);
      await this.verify(signal, epoch);
      if (sequence === this.sequence) this.publish({ cart });
      return true;
    } catch (error) {
      if (sequence !== this.sequence || signal.aborted) return false;
      const uncertain =
        sent &&
        this.journal !== undefined &&
        (!(error instanceof ApiError) ||
          error.kind !== "http" ||
          (error.status ?? 500) >= 500);
      if (!uncertain) this.journal = undefined;
      this.publish({ error, uncertain });
      if (!uncertain) {
        try {
          const cart = await readCart(signal);
          await this.verify(signal, epoch);
          if (sequence === this.sequence) this.publish({ cart });
        } catch {
          // The preceding snapshot cannot be called current if conflict recovery also failed.
          if (sequence === this.sequence) this.publish({ cart: undefined });
        }
      }
      return false;
    } finally {
      if (sequence === this.sequence) this.publish({ busy: false });
    }
  }
}
