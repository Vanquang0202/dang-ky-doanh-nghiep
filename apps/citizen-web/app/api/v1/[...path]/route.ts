import { NextRequest } from "next/server";
import { forward } from "../../../../../../libs/portal/proxy";
function handle(req: NextRequest) {
  const path=req.nextUrl.pathname;
  const uuid="[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}";
  const detail=new RegExp(`^/api/v1/applications/${uuid}$`).test(path);
  const draft=new RegExp(`^/api/v1/applications/${uuid}/draft$`).test(path);
  const upload=new RegExp(`^/api/v1/applications/${uuid}/files$`).test(path);
  const content=new RegExp(`^/api/v1/applications/${uuid}/files/${uuid}/content$`).test(path);
  const submit=new RegExp(`^/api/v1/applications/${uuid}/submit$`).test(path);
  const history=new RegExp(`^/api/v1/applications/${uuid}/history$`).test(path);
  const result=new RegExp(`^/api/v1/applications/${uuid}/result$`).test(path);
  const resubmit=new RegExp(`^/api/v1/applications/${uuid}/resubmit$`).test(path);
  const allowed=req.method==="GET" ? /^\/api\/v1\/(?:procedures(?:\/[\w-]+)?|applications)$/.test(path) || detail || content || history || result :
      req.method==="POST" ? /^\/api\/v1\/(?:procedures\/[\w-]+\/validate|applications)$/.test(path) || upload || submit || resubmit :
      req.method==="PUT" && draft;
  return forward(req,allowed);
}
export {handle as GET,handle as POST,handle as PUT};
