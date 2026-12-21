import http from "node:http";
import assert from "node:assert/strict";
import {readFileSync} from "node:fs";
import {execFileSync} from "node:child_process";
import {parseEnv} from "node:util";
const env=parseEnv(readFileSync(".env","utf8")), demo=JSON.parse(readFileSync(".local/demo.json","utf8"));
const base="http://127.0.0.1:"+env.CITIZEN_API_PORT+"/api/v1", officer=base.replace(env.CITIZEN_API_PORT,env.OFFICER_API_PORT);
const sql=q=>execFileSync("docker",["compose","exec","-T","postgres","psql","-U","dkdn","-At","-v","ON_ERROR_STOP=1","-c",q],{encoding:"utf8"}).trim();
const counts=()=>sql("select "+["applications","application_submissions","attachments","draft_attachments","application_status_history","application_results","stored_files"].map(t=>"(select count(*) from "+t+")").join(","));
const before=counts();
function request(url,options){
 return new Promise((resolve,reject)=>{
   const req=http.request(url,{...options,agent:false},res=>{
     let text="";res.setEncoding("utf8");res.on("data",chunk=>text+=chunk);
     res.on("end",()=>resolve({status:res.statusCode,json:()=>JSON.parse(text)}));res.on("error",reject);
   });req.on("error",reject);req.setTimeout(15000,()=>req.destroy(new Error("Timeout")));req.end(options.body);
 });
}
async function login(url,login){
 const r=await request(url+"/auth/login",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({login,password:demo[login]})});assert.equal(r.status,200);return (await r.json()).accessToken;
}
const token=await login(base,"dan01"), staff=await login(officer,"canbo01");
async function call(path,status,body,auth=token,url=base){
 const r=await request(url+path,{method:body?"POST":"GET",headers:{Authorization:"Bearer "+auth,"Content-Type":"application/json"},body:JSON.stringify(body)});
 assert.equal(r.status,status,path);return r.json();
}
const list=await call("/procedures",200);assert.equal(list.items.length,Number(sql("select count(*) from procedures where active")));
const fixture=process.argv.includes("--fixture");
const code=fixture?"P04":"P01";
const form=await call("/procedures/"+code,200);assert.equal(form.revisionNo,fixture?2:6);
assert.equal(form.schemaId,sql("select s.id from form_schemas s join procedures p on p.id=s.procedure_id where p.code='"+code+"' and s.state='PUBLISHED'"));
assert.deepEqual(form.schemaJson,JSON.parse(sql("select schema_json from form_schemas where id='"+form.schemaId+"'")));
const data=Object.fromEntries(form.schemaJson.components.map(f=>[f.key,f.type==="number"?100:f.type==="select"?f.data.values[0].value:"Thử nghiệm"]));
const validate=(input,status,id=form.schemaId)=>call("/procedures/"+code+"/validate",status,{schemaId:id,data:input});
assert.ok((await validate(data,200)).valid);
const invalids=[{},[],{...data,other:true}];
if(fixture)invalids.push({...data,demoName:123},{...data,demoName:"x".repeat(81)});
else invalids.push({...data,vonDieuLe:"100"},{...data,nganhNghe:"INVALID"});
for(const bad of invalids)await validate(bad,422);
for(const state of ["DRAFT","RETIRED"]){
 const id=sql("select id from form_schemas where state='"+state+"' limit 1");assert.ok(id);await validate(data,409,id);
}
assert.equal((await call("/procedures/P02",200)).schemaId,null);
await call("/procedures/UNKNOWN",404);await call("/procedures",401,undefined,staff);await call("/procedures",401,undefined,token,officer);
assert.equal(before,counts());console.log("PASS "+code+" schema, valid/invalid data, unpublished, stale IDs, portal isolation and application table counts",before);
