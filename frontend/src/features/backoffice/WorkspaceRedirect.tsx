import {Navigate,useParams} from "react-router";
/** Compatibility URL only; destination revalidates the normal session/store authority. */
export function WorkspaceRedirect({page}:{page:"work"|"inventory"}){const {id}=useParams();return <Navigate replace to={`/backoffice/${page}${id?`?id=${encodeURIComponent(id)}`:""}`}/>;}
