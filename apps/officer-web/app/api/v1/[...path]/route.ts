import { NextRequest } from "next/server";
import { forward } from "../../../../../../libs/portal/proxy";

function handler(request: NextRequest) {
  const path = request.nextUrl.pathname;
  const list = /^\/api\/v1\/(procedures|document-types)$/.test(path);
  const revisions = /^\/api\/v1\/procedures\/P0[1-5]\/schemas$/.test(path);
  const detail = /^\/api\/v1\/schemas\/[a-f0-9-]{36}$/.test(path);
  const publish = /^\/api\/v1\/schemas\/[a-f0-9-]{36}\/publish$/.test(path);
  const uuid = "[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}";
  const applications = path === "/api/v1/applications";
  const application = new RegExp(`^/api/v1/applications/${uuid}$`).test(path);
  const content = new RegExp(`^/api/v1/applications/${uuid}/submissions/[1-9]\\d*/files/${uuid}/content$`).test(path);
  const transition = new RegExp(`^/api/v1/applications/${uuid}/(?:receive|review|supplement|approve|reject)$`).test(path);
  return forward(request, (request.method === "GET" && (list || revisions || detail || applications || application || content))
    || (request.method === "POST" && (revisions || publish || transition)) || (request.method === "PUT" && detail));
}

export { handler as GET, handler as POST, handler as PUT };
