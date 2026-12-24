import { readFile } from "node:fs/promises";
import path from "node:path";
export const dynamic = "force-static";
export async function GET() {
  const files = ["bootstrap/dist/css/bootstrap.min.css","@formio/js/dist/formio.full.min.css"];
  const css = await Promise.all(files.map(file=>readFile(path.resolve(process.cwd(),"../../node_modules",file),"utf8")));
  return new Response("@scope (:is(.manager, .officer-applications) .io) {"+css.join("\n")+"}",{headers:{"Content-Type":"text/css"}});
}
