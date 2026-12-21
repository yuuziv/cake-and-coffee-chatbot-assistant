import {
  useEffect,
  useState,
  useSyncExternalStore,
  type ReactNode,
} from "react";
import { useSession } from "../../shared/session/sessionContext";
import { CartCoordinator } from "./CartCoordinator";
import { CartContext } from "./cartContext";

export function CartProvider({ children }: { children: ReactNode }) {
  const session = useSession();
  const [coordinator] = useState(() => new CartCoordinator(session.boundary));
  const state = useSyncExternalStore(
    coordinator.subscribe,
    coordinator.snapshot,
  );
  useEffect(() => {
    const unsubscribe = session.boundary.subscribe((hard) => {
      coordinator.reset(hard);
      if (!session.boundary.locked) void coordinator.load();
    });
    const channel =
      typeof BroadcastChannel === "undefined"
        ? null
        : new BroadcastChannel("doancnpm-cart");
    const unbindChange = coordinator.bindChange(() =>
      channel?.postMessage("changed"),
    );
    if (channel)
      channel.onmessage = (event: MessageEvent<unknown>) => {
        if (event.data === "changed" && !session.boundary.locked) {
          coordinator.reset(false);
          void coordinator.load();
        }
      };
    const onFocus = () => { if (!session.boundary.locked) void coordinator.load(); };
    window.addEventListener("focus", onFocus);
    return () => {
      window.removeEventListener("focus", onFocus);
      unsubscribe();
      unbindChange();
      channel?.close();
      coordinator.reset();
    };
  }, [session.boundary, coordinator]);
  useEffect(() => {
    if (
      (session.status === "success" || session.status === "error") &&
      !session.busy &&
      !coordinator.snapshot().cart &&
      !coordinator.snapshot().error
    )
      void coordinator.load();
  }, [session.identity?.id, session.status, session.busy, coordinator]);
  return <CartContext value={{ state, coordinator }}>{children}</CartContext>;
}
