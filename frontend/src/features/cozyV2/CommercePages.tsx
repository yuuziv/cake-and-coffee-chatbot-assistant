import { Navigate, useSearchParams } from "react-router";
import { isUuid } from "../../shared/lib/uuid";
import { journeyHref } from "../orderRequests/journeyApi";


export function ReceivedPage() {
  const [parameters] = useSearchParams();
  const requestId = parameters.get("requestId");
  return isUuid(requestId)
    ? <Navigate replace to={journeyHref("request", requestId)} />
    : <Navigate replace to="/orders" state={{ missingReceipt: true }} />;
}
