import type { Authority } from "../backoffice/api";

export function staffWorkspace(context: Authority | null | undefined) {
  return !!context && !context.owner && !context.manager;
}
