import { NextRequest } from "next/server";
import { forward } from "../../../../../../libs/portal/proxy";
function handle(req: NextRequest) {
  const path=req.nextUrl.pathname;
  const uuid="[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}";
  const upload=new RegExp(`^/api/v1/applications/${uuid}/files$`).test(path);
  const content=new RegExp(`^/api/v1/applications/${uuid}/files/${uuid}/content$`).test(path);
  const submit=new RegExp(`^/api/v1/applications/${uuid}/submit$`).test(path);
  const allowed=req.method==="GET" ? /^\/api\/v1\/(?:procedures(?:\/[\w-]+)?|applications(?:\/[\w-]+)?)$/.test(path) || content :
      req.method==="POST" ? /^\/api\/v1\/(?:procedures\/[\w-]+\/validate|applications)$/.test(path) || upload || submit :
      req.method==="PUT" && /^\/api\/v1\/applications\/[\w-]+\/draft$/.test(path);
  return forward(req,allowed);
}
export {handle as GET,handle as POST,handle as PUT};
