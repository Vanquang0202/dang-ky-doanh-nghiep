import { NextRequest } from "next/server";

export async function proxy(request: NextRequest) {
  const path = request.nextUrl.pathname;
  const login = path === "/api/v1/auth/login" && request.method === "POST";
  const me = path === "/api/v1/me" && request.method === "GET";
  if (!login && !me) return new Response(null, { status: 404 });

  try {
    const response = await fetch(process.env.API_URL + path, {
      method: request.method,
      headers: login ? { "Content-Type": "application/json" }
        : { Authorization: request.headers.get("Authorization") ?? "" },
      body: login ? await request.text() : undefined,
      cache: "no-store",
      redirect: "error",
      signal: AbortSignal.timeout(8000),
    });
    return new Response(response.body, {
      status: response.status,
      headers: { "Content-Type": "application/json", "Cache-Control": "no-store" },
    });
  } catch {
    return Response.json({ code: "API_UNAVAILABLE" }, { status: 503 });
  }
}
