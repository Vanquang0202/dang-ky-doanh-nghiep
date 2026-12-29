"use client";
import {useEffect,useRef,useState} from "react";
import {useParams} from "next/navigation";
import {useRouter} from "next/navigation";
import {preinit} from "react-dom";
import Link from "next/link";
import Script from "next/script";
import {useSession} from "../../../../../libs/portal/session";
import {request,errorText,Draft} from "../../applications/api";
import "./style.css";

type Component = {type:string;label:string;key:string;validate?:{minLength?:number;maxLength?:number};components?:Component[]; initEmpty?:boolean};
type Doc = {id:string;label:string;mode:string;minFiles:number;maxFiles:number;maxFileSize:number;allowedFormats:string[]};
type Detail = {procedure:{name:string};schemaId:string|null;revisionNo:number;schemaJson:{display:string;components:Component[]};documents:Doc[]};
type Renderer = {destroy:()=>void;submission:{data:Record<string,unknown>};checkValidity:(data:object,dirty:boolean)=>boolean;on:(event:string,fn:()=>void)=>void};
type Runtime = {createForm:(el:HTMLElement,schema:object,options:object)=>Promise<Renderer>};

export default function ProcedureForm(){
  const {code}=useParams<{code:string}>();
  const router=useRouter();
  const {session,update}=useSession();
  const token=session?.token;
  const [form,setForm]=useState<Detail>();
  const [message,setMessage]=useState("");
  const [formioError,setFormioError]=useState("");
  const [result,setResult]=useState("");
  const [required,setRequired]=useState<string[]>([]);
  const [ready,setReady]=useState(false);
  const [mounted,setMounted]=useState(false);
  const [busy,setBusy]=useState(false);
  const [changed,setChanged]=useState(false);
  const [created,setCreated]=useState<{id:string;etag:string|null}|null>(null);
  const mount=useRef<HTMLDivElement>(null);
  const renderer=useRef<Renderer|null>(null);
  const checkedData=useRef<string|null>(null);
  const busyRef=useRef(false);
  const url="/api/v1/procedures/"+encodeURIComponent(code);
  useEffect(()=>{
    if(!token)return;
    const signal=new AbortController();
    setForm(undefined);setMessage("Đang tải biểu mẫu…");setChanged(false);setCreated(null);
    fetch(url,{headers:{Authorization:"Bearer "+token},signal:signal.signal}).then(async r=>{
      if(!r.ok)throw Error(r.status===404?"Thủ tục không tồn tại hoặc đã ngừng áp dụng.":"Không tải được biểu mẫu.");
      setForm(await r.json());setMessage("");
    }).catch(e=>{if(!signal.signal.aborted)setMessage(e.message)});
    return ()=>signal.abort();
  },[url,token]);
  useEffect(()=>{
    if(!ready || !form?.schemaId || !mount.current)return;
    const el=document.createElement("div");mount.current.replaceChildren(el);
    let active=true;
    const schema=structuredClone(form.schemaJson);
    for(const f of schema.components)if(f.type==="datagrid") f.initEmpty=!f.validate?.minLength;
    setFormioError("");
    const renderFailure=(message:string)=>{if(active){setMounted(false);setFormioError(message)}};
    const io=(window as unknown as {Formio?:Runtime}).Formio;
    if(typeof io?.createForm!=="function") renderFailure("Không thể khởi tạo Form.io. Vui lòng tải lại trang.");
    else try {
      io.createForm(el,schema,{noEval:true,language:"vi",i18n:{vi:{"Add Another":"Thêm dòng","Add Another Row":"Thêm dòng","required":"Cần nhập {{field}}."}}}).then(instance=>{
        if(!active){instance.destroy();return}
        renderer.current=instance;setMounted(true);
        instance.on("change",()=>{if(active && checkedData.current !== JSON.stringify(instance.submission.data)){setResult("");setRequired([])}});
      }).catch(()=>renderFailure("Không thể hiển thị biểu mẫu. Vui lòng tải lại trang."));
    } catch { renderFailure("Không thể khởi tạo Form.io. Vui lòng tải lại trang."); }
    return ()=>{active=false;checkedData.current=null;renderer.current?.destroy();renderer.current=null;setMounted(false);el.remove()};
  },[form,ready]);
  async function validate(){
    const instance=renderer.current;
    if(!instance || !form)return;
    const data=instance.submission.data;
    const valid=instance.checkValidity(data,true);
    const snapshot=JSON.stringify(data);
    checkedData.current=snapshot;
    setBusy(true);setResult("");setRequired([]);
    try{
      const r=await fetch(url+"/validate",{method:"POST",headers:{Authorization:"Bearer "+token,"Content-Type":"application/json"},body:JSON.stringify({schemaId:form.schemaId,data})});
      const body=await r.json();
      if(r.status===409){setChanged(true);return}
      if(instance!==renderer.current || snapshot!==JSON.stringify(instance.submission.data))return;
      if(!r.ok){setResult(body.errors?.map((e:{path:string;message:string})=>e.path+" — "+e.message).join("\n") || "Không kiểm tra được thông tin.");return}
      if(!valid){setResult("Vui lòng kiểm tra các trường được đánh dấu.");return}
      setRequired(body.requiredDocumentIds);setResult("Thông tin hợp lệ.");
    }catch{setResult("Không kết nối được dịch vụ kiểm tra.")}finally{setBusy(false)}
  }
  async function createDraft(){
    if(!form?.schemaId || busyRef.current || !token || !renderer.current)return;
    const snapshot=JSON.stringify(renderer.current.submission.data);
    busyRef.current=true;
    setBusy(true);setResult("");
    let target=created;
    try{
      if(!target){
        const response=await request<Draft>("/api/v1/applications",token,{
          method:"POST",body:JSON.stringify({procedureCode:code,schemaId:form.schemaId})
        });
        target={id:response.body.id,etag:response.etag};
        setCreated(target);
      }
      if(!target.etag)throw Error("Đã tạo hồ sơ nhưng thiếu ETag để lưu. Hãy mở hồ sơ từ danh sách, không tạo hồ sơ khác.");
      const response=await request<Draft>("/api/v1/applications/"+target.id+"/draft",token,{
        method:"PUT",headers:{"If-Match":target.etag},body:JSON.stringify({data:JSON.parse(snapshot),files:[]})
      });
      setCreated({id:target.id,etag:response.etag});
      if(snapshot===JSON.stringify(renderer.current?.submission.data))router.push("/applications/"+target.id);
      else setResult("Đã lưu dữ liệu trước đó. Bạn vừa nhập thêm thông tin; nhấn Lưu vào hồ sơ để lưu tiếp.");
    }catch(error){
      if((error as {status?:number}).status===401)update(null);
      const status=(error as {status?:number}).status;
      const missingEtag=error instanceof Error && error.message.startsWith("Đã tạo hồ sơ nhưng thiếu ETag");
      setResult((missingEtag?error.message:errorText(error))+
        (target ? "\nHồ sơ đã tạo nhưng dữ liệu đang nhập chưa được lưu. Mã hồ sơ: "+target.id+
          (status===412?". Hồ sơ đã thay đổi; hãy đối chiếu trước khi lưu lại.":missingEtag?". Hãy mở hồ sơ từ danh sách.":". Nhấn Lưu vào hồ sơ để thử lại; hệ thống sẽ không tạo hồ sơ mới.") : ""));
      if(!target && (error as {body?:{code?:string}}).body?.code==="PUBLISHED_CHANGED")setChanged(true);
    }finally{busyRef.current=false;setBusy(false)}
  }
  preinit("/formio.css",{as:"style"});
  return <div className="citizen-form">
    <Script src="/formio.js" onReady={()=>setReady(true)} onError={()=>setFormioError("Không tải được Form.io. Vui lòng tải lại trang.")}/>
    <Link href="/#procedures">← Danh sách thủ tục</Link>
    <h1>{form?.procedure.name || "Biểu mẫu thủ tục"}</h1><p role="status">{message}</p>
    {formioError && <p role="alert">{formioError}</p>}
    {form && !form.schemaId && <p>Thủ tục chưa có biểu mẫu đang áp dụng.</p>}
    {form?.schemaId && <><p>Phiên bản {form.revisionNo}</p><div className="renderer" ref={mount}/>
    <h2>Giấy tờ cần chuẩn bị</h2>{!form.documents.length && <p>Phiên bản này chưa cấu hình giấy tờ.</p>}
    <ul>{form.documents.map(d=><li key={d.id}><b>{d.label}</b> · {d.mode==="REQUIRED"?"Bắt buộc":d.mode==="OPTIONAL"?"Không bắt buộc":required.includes(d.id)?"Bắt buộc theo thông tin đã kiểm tra":"Theo điều kiện"}
      <div>{d.minFiles}–{d.maxFiles} file · Tối đa {d.maxFileSize/1048576} MB/file · {d.allowedFormats.join(", ")}</div></li>)}</ul>
    {changed?<p role="alert">Phiên bản đang áp dụng đã thay đổi. <a href={location.pathname}>Mở lại biểu mẫu mới</a></p>:
    <div className="draft-actions"><button type="button" disabled={!mounted || busy} onClick={validate}>{busy?"Đang xử lý…":"Kiểm tra thông tin"}</button><button type="button" disabled={!mounted || busy} onClick={createDraft}>{created?"Lưu vào hồ sơ":"Tạo hồ sơ nháp"}</button></div>}
    <p role="status">{result}</p></>}
  </div>;
}
