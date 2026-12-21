import { createContext, useContext } from "react";
import type { CartCoordinator, CartState } from "./CartCoordinator";
export const CartContext = createContext<{
  state: CartState;
  coordinator: CartCoordinator;
} | null>(null);
export function useCart() {
  const value = useContext(CartContext);
  if (!value) throw new Error("Cart provider missing");
  return value;
}
