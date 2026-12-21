import {mkdtempSync,mkdirSync,readFileSync,writeFileSync,unlinkSync} from "node:fs";
import {resolve,join} from "node:path";
import {execFileSync} from "node:child_process";
import {randomBytes} from "node:crypto";
import {setTimeout as delay} from "node:timers/promises";
import http from "node:http";
import assert from "node:assert/strict";

const root=resolve("."), project="dkdn-regression-"+randomBytes(5).toString("hex");
const formsOnly=process.argv.includes("--forms-only");
const browserOnly=process.argv.includes("--browser-only");
mkdirSync(".local",{recursive:true});
const cwd=mkdtempSync(resolve(".local","regression-"));
const env={...process.env,COMPOSE_PROJECT_NAME:project,COMPOSE_FILE:join(root,"compose.yaml"),UI_EVIDENCE:join(root,".local","evidence","pr18",project)};
mkdirSync(env.UI_EVIDENCE,{recursive:true});
const file=join(cwd,".env");
writeFileSync(file,readFileSync(".env.example","utf8").replace(/(_PORT=)\d+/g,"$10"));
const compose=(args,output=false)=>execFileSync("docker",["compose",...args],{cwd,env,stdio:output?"pipe":"inherit",encoding:"utf8"});
const node=(script,...args)=>execFileSync(process.execPath,[join(root,script),...args],{cwd,env,stdio:"inherit"});
function request(url,body,token,match){
 return new Promise((resolve,reject)=>{
  const req=http.request(url,{method:body?"POST":"GET",agent:false,headers:{"Content-Type":"application/json",...(token?{Authorization:"Bearer "+token}:{}),...(match?{"If-Match":match}:{})}},res=>{
    let data="";res.on("data",c=>data+=c);res.on("end",()=>resolve({status:res.statusCode,data}));res.on("error",reject);
  });req.on("error",reject);req.setTimeout(12000,()=>req.destroy());req.end(JSON.stringify(body));
 });
}
try {
 node("infra/demo.mjs","init");
 compose(["up","-d","--build","citizen-web","officer-web"]);
 const ports={};
 for(const [service,port] of [["citizen-web",3000],["officer-web",3000],["citizen-api",8080],["officer-api",8080]]){
   ports[service]=compose(["port",service,String(port)],true).trim().split(":").at(-1);
 }
 let config=readFileSync(file,"utf8");
 for(const [service,port] of Object.entries(ports))config=config.replace(service.toUpperCase().replace("-","_")+"_PORT=0",service.toUpperCase().replace("-","_")+"_PORT="+port);
 writeFileSync(file,config);
 for(const name of ["citizen-api","officer-api"]){
   let ready=false;
   for(let i=0;i<90&&!ready;i++){try{ready=(await request("http://127.0.0.1:"+ports[name]+"/actuator/health")).status===200}catch{}if(!ready)await delay(1000)}
   assert.ok(ready,name+" readiness");
 }
 node("infra/demo.mjs","seed");
 if (!formsOnly && !browserOnly) {
   node("tests/auth.mjs",project);
   node("tests/forms.mjs");
 }
 if (!browserOnly) node("tests/forms-browser.mjs","--publish");
 if (browserOnly) node("tests/browser.mjs");
 if (!formsOnly && !browserOnly) {
   node("tests/citizen-browser.mjs");
   // P04 has just been published twice by the browser test, with its own temporary records.
   node("tests/citizen-form.mjs","--fixture");
   node("tests/browser.mjs");
   node("tests/publish.mjs");
 }
 console.log(formsOnly ? "PASS isolated Form.io Builder test" : browserOnly ? "PASS isolated portal browser test" : "PASS isolated portal regression");
} finally {
 try {compose(["down","-v"])} finally {
   for(const name of [file,join(cwd,".local","demo.json")])try{unlinkSync(name)}catch(e){if(e.code!=="ENOENT")throw e}
 }
}
