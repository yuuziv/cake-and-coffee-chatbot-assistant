import { ApiError, requestJson } from "../api/http";
import { parseCsrf, parseIdentity } from "./contracts";
export const sessionKey = ["identity", "me"] as const;
export const csrf = (signal: AbortSignal) => requestJson("/auth/csrf", parseCsrf, signal, {});
export async function me(signal: AbortSignal) {
  try { return await requestJson("/auth/me", parseIdentity, signal, {}); }
  catch (error) {
    if (error instanceof ApiError && error.status === 401) return null;
    throw error;
  }
}
