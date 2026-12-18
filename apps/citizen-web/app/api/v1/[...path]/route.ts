import { NextRequest } from "next/server";
import { forward } from "../../../../../../libs/portal/proxy";
function handle(req: NextRequest) {
  const path=req.nextUrl.pathname;
  return forward(req,req.method==="GET" ? /^\/api\/v1\/procedures(?:\/[\w-]+)?$/.test(path) :
      /^\/api\/v1\/procedures\/[\w-]+\/validate$/.test(path));
}
export {handle as GET,handle as POST};
