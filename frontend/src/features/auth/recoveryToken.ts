import { validPassword } from "./passwordPolicy";
type RecoveryPurpose = "verification" | "reset";
type LinkCredential = { purpose: RecoveryPurpose; token: string; invalid: boolean };
let captured: LinkCredential | undefined;
let revision = 0;
const listeners = new Set<() => void>();
export const recoveryLinkRevision = () => revision;
export const subscribeRecoveryLink = (listener: () => void) => {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
};

/** Run before router/providers so URL credentials never enter router history state. */
export function captureRecoveryLink() {
  const purpose = /^\/verify-email\/?$/i.test(window.location.pathname) ? "verification"
    : /^\/reset-password\/?$/i.test(window.location.pathname) ? "reset" : undefined;
  if (!purpose || (!window.location.hash && !window.location.search)) return;
  if (window.location.hash === "#main" && !window.location.search) return; // Existing keyboard skip/top link.
  const match = /^#token=([A-Za-z0-9_-]{43})$/.exec(window.location.hash);
  if (captured) captured.token = "";
  captured = { purpose, token: window.location.search ? "" : match?.[1] ?? "", invalid: !!window.location.search || !match };
  // Preserve the router/browser entry and its noncredential state; never copy URL input to state.
  window.history.replaceState(window.history.state, "", window.location.pathname);
  revision++;
  listeners.forEach(listener => listener());
}
export function recoveryCredential(purpose: RecoveryPurpose) {
  return captured?.purpose === purpose ? captured : undefined;
}
export function detachRecoveryCredential(purpose?: RecoveryPurpose) {
  if (!purpose || captured?.purpose === purpose) captured = undefined;
}
export function installRecoveryLinkCapture() {
  captureRecoveryLink();
  // Register before BrowserRouter: same-document mail links and Back/Forward are scrubbed first.
  const onHistory = () => {
    if (window.location.hash || window.location.search) { captureRecoveryLink(); return; }
    // Back/Forward to a scrubbed entry cannot resurrect the in-memory credential.
    if (captured) captured.token = "";
    captured = undefined;
    revision++;
    listeners.forEach(listener => listener());
  };
  window.addEventListener("popstate", onHistory);
  window.addEventListener("hashchange", captureRecoveryLink);
  return () => {
    window.removeEventListener("popstate", onHistory);
    window.removeEventListener("hashchange", captureRecoveryLink);
  };
}
export function validRecoveryPassword(password: string) {
  return validPassword(password);
}
export function validRecoveryEmail(email: string) {
  return email.length <= 254 && /^[\x21-\x7e]+$/.test(email) && /^[^@\s]+@[^@\s]+$/.test(email);
}
