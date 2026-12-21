"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { preinit } from "react-dom";
import dynamic from "next/dynamic";
import Link from "next/link";
import { useSession } from "../../../../libs/portal/session";
import { Documents, documentErrors } from "./Documents";
import type { Detail, Item, Revision } from "./types";


import "./forms.css";

const Builder = dynamic(() => import("./Builder"), { ssr: false });

function statusLabel(state: string) {
  if (state === "PUBLISHED") return "Đang áp dụng";
  if (state === "RETIRED") return "Ngừng áp dụng";
  return "Bản nháp";
}

export default function FormsPage() {
  const { session } = useSession();
  if (!session) return null;
  if (!session.user.roles.includes("FORM_MANAGER")) {
    return <section><h1>Không có quyền truy cập</h1><Link href="/">Về tài khoản</Link></section>;
  }
  return <Workspace token={session.token}/>;
}

function Workspace({ token }: { token: string }) {
  const { update } = useSession();
  const [procedures, setProcedures] = useState<Item[]>([]);
  const [types, setTypes] = useState<Item[]>([]);
  const [search,setSearch] = useState("");
  const [code, setCode] = useState("");
  const [versions, setVersions] = useState<Revision[]>([]);
  const [cursor, setCursor] = useState<number | null>(null);
  const [detail, setDetail] = useState<Detail>();
  const [published, setPublished] = useState<Revision | null>(null);
  const confirmPublish = useRef<HTMLDialogElement>(null);
  const readonly = detail?.state !== "DRAFT";
  const [etag, setEtag] = useState("");
  const [dirty, setDirty] = useState(false);
  const [step, setStep] = useState(0);
  const preview = step === 3 || (readonly && step === 1);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState("");
  const [error, setError] = useState("");

  const api = useCallback(async (path: string, method = "GET", body?: object, match?: string) => {
    const headers = new Headers({ Authorization: "Bearer " + token, "Content-Type": "application/json" });
    if (match) headers.set("If-Match", match);
    const response = await fetch("/api/v1" + path, {
      method, headers, cache: "no-store", body: body && JSON.stringify(body),
    });
    if (response.status === 401) update(null);
    const data = await response.json();
    if (!response.ok) throw Error(data.message || (response.status === 403
      ? "Không có quyền truy cập." : "Không thể thực hiện yêu cầu. Vui lòng thử lại."));
    return { data, tag: response.headers.get("etag") || "" };
  }, [token, update]);

  useEffect(() => {
    let active = true;
    Promise.all([api("/procedures"), api("/document-types")]).then(([p, t]) => {
      if (active) { setProcedures(p.data.items); setTypes(t.data.items); }
    }).catch(() => { if (active) setError("Không tải được danh mục."); });
    return () => { active = false; };
  }, [api]);

  async function run(task: () => Promise<void>) {
    setBusy(true);
    setError("");
    setMessage("");
    try { await task(); }
    catch (e) { setError(e instanceof Error && !(e instanceof TypeError) ? e.message : "Không kết nối được máy chủ."); }
    finally { setBusy(false); }
  }

  useEffect(() => {
    if (!dirty) return;
    const unload = (e: BeforeUnloadEvent) => { e.preventDefault(); e.returnValue = ""; };
    const leave = (e: MouseEvent) => {
      const link = (e.target as HTMLElement).closest("a[href]");
      const logout = (e.target as HTMLElement).closest(".dk-topbar-logout,.dk-sidebar-logout");
      if ((!link || link.getAttribute("href")?.startsWith("#")) && !logout) return;
      if (!discard()) { e.preventDefault(); e.stopPropagation(); }
    };
    window.addEventListener("beforeunload", unload);
    document.addEventListener("click", leave, true);
    return () => { window.removeEventListener("beforeunload", unload); document.removeEventListener("click", leave, true); };
  }, [dirty]);

  function discard() {
    if (dirty && !window.confirm("Bạn có thay đổi chưa lưu. Bạn có muốn rời khỏi trang không?")) return false;
    return true;
  }

  async function list(value: string, next?: number) {
    const { data } = await api("/procedures/" + value + "/schemas" + (next ? "?cursor=" + next : ""));
    setCode(value);
    setPublished(data.published);
    setVersions(prev => next ? [...prev, ...data.items] : data.items);
    setCursor(data.nextCursor);
    setDetail(undefined);
    setDirty(false);
  }

  function open(data: Detail, tag: string) {
    if (data.state === "PUBLISHED") setPublished(data);
    setDetail(data);
    setEtag(tag);
    setDirty(false);
    setStep(data.state === "DRAFT" ? 0 : 3);
  }

  async function publish() {
    if (!detail || readonly || dirty || !etag) return;
    const { data, tag } = await api("/schemas/" + detail.id + "/publish", "POST",
      { expectedPublishedId: published?.id ?? null }, etag);
    open(data, tag);
    setMessage("Đã phát hành phiên bản " + data.revisionNo + ". Đây là biểu mẫu thử nghiệm local.");
  }

  async function create(cloneFromId?: string) {
    const { data, tag } = await api("/procedures/" + code + "/schemas", "POST", { cloneFromId });
    open(data, tag);
    setMessage("Đã tạo bản nháp số " + data.revisionNo + ".");
  }

  function edit(patch: Partial<Detail>) {
    setDetail(prev => prev && { ...prev, ...patch });
    setDirty(true);
    setMessage("");
    setError("");
  }

  async function save() {
    if (!detail || !etag) throw Error("Thiếu phiên bản cập nhật. Hãy mở lại bản nháp.");
    if (detail.documents.some(doc=>Object.values(documentErrors(doc)).some(Boolean))) { setStep(2); throw Error("Kiểm tra các giấy tờ được đánh dấu bên dưới."); }
    const documents = detail.documents.map(doc => {
      let conditionJson = doc.conditionJson;
      if (typeof conditionJson === "string") {
        try { conditionJson = JSON.parse(conditionJson); }
        catch { throw Error("Điều kiện giấy tờ sai định dạng JSON."); }
      }
      return { ...doc, conditionJson, allowedFormats: doc.allowedFormats.map(x => x.trim()) };
    });
    const { data, tag } = await api("/schemas/" + detail.id, "PUT",
      { schemaJson: detail.schemaJson, documents, sourceRef: detail.sourceRef }, etag);
    open(data, tag);
    setStep(step);
    setMessage("Đã lưu bản nháp thành công.");
  }

  preinit("/formio.css", { as: "style" });
  return <div className="manager">

    <h1>Quản lý biểu mẫu</h1>
    <label htmlFor="procedure">Thủ tục đăng ký doanh nghiệp</label>
    <input aria-label="Tìm thủ tục" type="search" placeholder="Tìm theo mã hoặc tên thủ tục" value={search} onChange={e=>setSearch(e.target.value)}/>
    <select id="procedure" value={code} disabled={busy} onChange={e => {
      const selected = e.target.value;
      if (discard()) run(() => list(selected));
    }}>
      <option value="" disabled>Chọn thủ tục</option>
      {procedures.filter(p=>p.code===code || (p.code+" "+p.name).toLocaleLowerCase("vi").includes(search.trim().toLocaleLowerCase("vi"))).map(p => <option key={p.id} value={p.code}>{p.code} · {p.name}</option>)}
    </select>
    {error && <p role="alert">{error}</p>}
    <p role="status">{busy ? "Đang xử lý…" : message}</p>
    {code && !detail && <>
      <div className="toolbar"><h2>Danh sách phiên bản</h2>
        <button className="primary" disabled={busy} onClick={() => run(() => create())}>Tạo bản nháp</button></div>
      <table className="versions"><thead><tr>
        <th>Phiên bản</th><th>Trạng thái</th><th>Lần cập nhật</th><th>Thao tác</th>
      </tr></thead><tbody>
        {versions.map(v => <tr key={v.id}><td>{v.revisionNo}</td>
          <td className={v.state}>{statusLabel(v.state)}</td>
          <td>{v.version}</td><td>
            <button disabled={busy} onClick={() => run(async () => {
              const result = await api("/schemas/" + v.id);
              open(result.data, result.tag);
            })}>{v.state === "DRAFT" ? "Chỉnh sửa" : "Xem chi tiết"}</button>
            <button disabled={busy} onClick={() => run(() => create(v.id))}>Sao chép</button>
          </td></tr>)}
        {!versions.length && <tr><td colSpan={4}>Chưa có phiên bản.</td></tr>}
      </tbody></table>
      {cursor && <button disabled={busy} onClick={() => run(() => list(code, cursor))}>Xem thêm</button>}
    </>}
    {detail && <div className="revision-editor" key={detail.id}>
      <div className="toolbar">
        <button disabled={busy} onClick={() => discard() && run(() => list(code))}>Về danh sách</button>
        <h2>Phiên bản {detail.revisionNo} · {statusLabel(detail.state)}{dirty && " · Chưa lưu"}</h2>
        {readonly && <button disabled={busy} onClick={() => run(() => create(detail.id))}>Sao chép thành bản nháp</button>}
        {detail.state === "DRAFT" && <>

          <button disabled={busy} onClick={() => run(save)}>Lưu bản nháp</button>
          {step === 3 && <button className="primary" disabled={busy || dirty || !etag || !detail.schemaJson.components.length}
            title={dirty ? "Lưu thay đổi trước khi phát hành" : undefined}
            onClick={() => confirmPublish.current?.showModal()}>Phát hành biểu mẫu</button>}
        </>}
      </div>
      {!readonly && <p>{busy ? "Đang xử lý yêu cầu." : dirty ? "Lưu thay đổi trước khi phát hành." : !detail.schemaJson.components.length ? "Thêm và lưu ít nhất một trường trước khi phát hành." : !etag ? "Mở lại phiên bản để phát hành." : ""}</p>}<dialog ref={confirmPublish} aria-labelledby="publish-title">
        <h2 id="publish-title">Phát hành phiên bản {detail.revisionNo}?</h2>
        <p>{procedures.find(p => p.code === code)?.name}</p>
        <p>{published ? "Phiên bản " + published.revisionNo + " sẽ ngừng áp dụng. " : ""}
          Sau khi phát hành, bạn chỉ có thể sửa bằng cách sao chép thành bản nháp mới.</p>
        <div className="toolbar">
          <button onClick={() => confirmPublish.current?.close()}>Hủy</button>
          <button className="primary" onClick={() => {
            confirmPublish.current?.close();
            run(publish);
          }}>Xác nhận phát hành</button>
        </div>
      </dialog>
      <nav className="toolbar" aria-label="Các bước cấu hình">{["Thông tin chung","Thiết kế biểu mẫu","Giấy tờ cần nộp","Xem trước"].map((name,index)=><button key={name} className={step === index ? "primary" : undefined} aria-current={step === index ? "step" : undefined} onClick={()=>setStep(index)}>{index+1}. {name}</button>)}</nav>
      <fieldset hidden={step !== 0} disabled={busy || readonly}>
        <legend>1. Thông tin chung</legend><label>Căn cứ biểu mẫu<input value={detail.sourceRef} onChange={e => edit({ sourceRef: e.target.value })}/></label>
      </fieldset>
      {(step === 1 || step === 3) && <><h2>{step === 3 ? "4. Xem trước và phát hành" : "2. Thiết kế biểu mẫu"}</h2>{!preview && <p>Chọn loại trường để thêm. Dùng nút Sửa trên từng dòng để cấu hình nhãn, mã và giới hạn.</p>}
      <div inert={busy || readonly}>
        <Builder schema={detail.schemaJson} preview={preview} change={schemaJson => edit({ schemaJson })}/>
      </div></>}
      <fieldset aria-label="Giấy tờ cần nộp" hidden={step !== 2} disabled={busy || readonly}>
        <Documents types={types} rules={detail.documents} change={documents => edit({ documents })}/>
      </fieldset>
    </div>}
  </div>;
}
