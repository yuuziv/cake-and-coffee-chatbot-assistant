import { useEffect } from "react";
import { useQuery } from "@tanstack/react-query";
import { ApiError, getJson } from "../../shared/api/http";
import { isUuid } from "../../shared/lib/uuid";
import { adminUsersKey } from "./access";
import { useAdminScope } from "./adminContext";
import { parseAdminPage, parseAdminUser, validAdminPage } from "./contracts";
export function useAdminUsers(page: number) {
  const scope = useAdminScope();
  const query = useQuery({ queryKey: [...adminUsersKey, scope.key, "page", page], enabled: validAdminPage(page),
    queryFn: async ({ signal }) => { scope.assertCurrent(); const data = await getJson(`/identity/users?page=${page}&size=20`, input => parseAdminPage(input, page), signal); signal.throwIfAborted(); scope.assertCurrent(); return data; },
    retry: false, staleTime: 0, gcTime: 0, refetchOnWindowFocus: false });
  useEffect(() => { if (query.error instanceof ApiError && [401, 403].includes(query.error.status ?? 0)) scope.denied(query.error.status!); }, [query.error, scope]);
  return query;
}
export function useAdminUser(id: string) {
  const scope = useAdminScope();
  const query = useQuery({ queryKey: [...adminUsersKey, scope.key, "detail", id], enabled: isUuid(id),
    queryFn: async ({ signal }) => { scope.assertCurrent(); const data = await getJson(`/identity/users/${id}`, input => parseAdminUser(input, id), signal); signal.throwIfAborted(); scope.assertCurrent(); return data; },
    retry: false, staleTime: 0, gcTime: 0, refetchOnWindowFocus: false });
  useEffect(() => { if (query.error instanceof ApiError && [401, 403].includes(query.error.status ?? 0)) scope.denied(query.error.status!); }, [query.error, scope]);
  return query;
}
