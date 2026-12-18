import { readFile } from "node:fs/promises";
import path from "node:path";

// Serve the installed browser bundle without evaluating its DOM code on the server.
export const dynamic = "force-static";

export async function GET() {
  const dist = path.resolve(process.cwd(), "../../node_modules/@formio/js/dist");
  const js = await readFile(path.join(dist, "formio.full.min.js"), "utf8");
  const license = await readFile(path.join(dist, "formio.full.min.js.LICENSE.txt"), "utf8");
  return new Response(license + "\n" + js, { headers: { "Content-Type": "application/javascript" } });
}
