import { requestJson } from "../../shared/api/http";
import { csrf } from "../../shared/session/api";
import { parseCart } from "./contracts";

export type CartCommand = {
  path: string;
  method: "POST" | "PATCH" | "DELETE";
  key: string;
  body?: object;
  ifMatch?: string;
};
export const readCart = (signal: AbortSignal) =>
  requestJson("/cart", parseCart, signal, {});
export async function writeCart(command: CartCommand, signal: AbortSignal) {
  const token = await csrf(signal);
  return requestJson(command.path, parseCart, signal, {
    method: command.method,
    idempotencyKey: command.key,
    csrf: token,
    ...(command.body ? { body: command.body } : {}),
    ...(command.ifMatch ? { ifMatch: command.ifMatch } : {}),
  });
}
