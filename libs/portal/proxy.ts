import { NextRequest } from "next/server";

export function proxy(request: NextRequest) {
  return forward(request, false);
}

export async function forward(request: NextRequest, forms: boolean) {
  const path = request.nextUrl.pathname;
  const login = path === "/api/v1/auth/login" && request.method === "POST";
  const me = path === "/api/v1/me" && request.method === "GET";
  if (!login && !me && !forms) return new Response(null, { status: 404 });
  const headers = new Headers();
  if (!login) headers.set("Authorization", request.headers.get("Authorization") ?? "");
  const contentType = request.headers.get("Content-Type");
  if (request.method !== "GET") headers.set("Content-Type", contentType ?? "application/json");
  const match = request.headers.get("If-Match");
  if (forms && match) headers.set("If-Match", match);
  const fileTransfer = path.endsWith("/files") && request.method === "POST"
    || path.endsWith("/content") && request.method === "GET";

  try {
    const response = await fetch(process.env.API_URL + path + (forms ? request.nextUrl.search : ""), {
      method: request.method,
      headers,
      body: request.method === "GET" ? undefined : await request.arrayBuffer(),
      cache: "no-store",
      redirect: "error",
      signal: AbortSignal.timeout(fileTransfer ? 90000 : 8000),
    });
    const output = new Headers({ "Cache-Control": "no-store" });
    output.set("Content-Type", response.headers.get("Content-Type") ?? "application/json");
    for (const name of ["etag", "location", ...(fileTransfer ? ["content-length", "content-disposition"] : [])]) {
      const value = response.headers.get(name);
      if (value) output.set(name, value);
    }
    return new Response(response.body, {
      status: response.status,
      headers: output,
    });
  } catch {
    return Response.json({ code: "API_UNAVAILABLE" }, { status: 503 });
  }
}
