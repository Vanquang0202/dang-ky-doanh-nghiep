import { NextRequest } from "next/server";
import { forward } from "../../../../../../libs/portal/proxy";
function handle(req: NextRequest) {
  const path=req.nextUrl.pathname;
  const allowed=req.method==="GET" ? /^\/api\/v1\/(?:procedures(?:\/[\w-]+)?|applications(?:\/[\w-]+)?)$/.test(path) :
      req.method==="POST" ? /^\/api\/v1\/(?:procedures\/[\w-]+\/validate|applications)$/.test(path) :
      req.method==="PUT" && /^\/api\/v1\/applications\/[\w-]+\/draft$/.test(path);
  return forward(req,allowed);
}
export {handle as GET,handle as POST,handle as PUT};
