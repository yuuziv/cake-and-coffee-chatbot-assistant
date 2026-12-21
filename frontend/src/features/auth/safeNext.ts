import { isUuid } from "../../shared/lib/uuid";

export function safeNext(value: string | null): string | null {
  if (
    !value ||
    !value.startsWith("/") ||
    value.startsWith("//") ||
    /[\\%#]/.test(value) ||
    [...value].some((c) => c.charCodeAt(0) <= 32)
  )
    return null;
  if (value === "/staff") return value;
  if (/^\/backoffice(?:\/(?:pos|orders|work|reservations|inventory|staff|permissions|reports|settings|security))?$/.test(value)) return value;
  const path = value.split("?")[0]!;
  const tracking=/^\/orders\/track\/(?:delivery|request)\/([^/]+)$/.exec(path);
  if(tracking&&isUuid(tracking[1]))return value;
  const inquiry = /^\/(?:staff\/)?delivery-inquiries\/([^/]+)$/.exec(path);
  if (inquiry && isUuid(inquiry[1])) return value;
  // ManagerGate remains authoritative after navigation. Allow only implemented
  // Manager routes; an arbitrary /manager prefix is not a safe continuation.
  if (["/manager", "/manager/categories", "/manager/ingredients", "/manager/measurement-units", "/manager/products", "/manager/products/new"].includes(path))
    return value;
  const managerProduct = /^\/manager\/products\/([^/]+)(?:\/variants\/([^/]+)\/recipe)?$/.exec(path);
  if (managerProduct && isUuid(managerProduct[1]) &&
      (managerProduct[2] === undefined || isUuid(managerProduct[2])))
    return value;
  return /^\/(?:shop(?:\/[0-9a-fA-F-]{36})?|cart|checkout|orders(?:\/[0-9a-fA-F-]{36})?|account|space)?$/.test(
    path,
  )
    ? value
    : null;
}
