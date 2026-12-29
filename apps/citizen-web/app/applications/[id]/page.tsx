"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { useParams } from "next/navigation";
import Link from "next/link";
import Script from "next/script";
import { preinit } from "react-dom";
import { useSession } from "../../../../../libs/portal/session";
import { ApplicationResult, AttachedFile, DocumentRule, Draft, HistoryEntry, SubmitResult, UploadedFile, request, errorText } from "../api";
import Documents from "./Documents";
import "../style.css";

type Renderer = { destroy: () => void; submission: { data: Record<string, unknown> }; setSubmission: (value: { data: Record<string, unknown> }) => Promise<unknown>; checkValidity: (data: object, dirty: boolean) => boolean; on: (event: string, handler: () => void) => void };
type Formio = { createForm: (element: HTMLElement, schema: object, options: object) => Promise<Renderer> };
type HttpError = { status?: number };
const fileKeys = (files: AttachedFile[]) => JSON.stringify(files
  .map(file => ({ documentId: file.documentId, fileId: file.fileId }))
  .sort((a, b) => `${a.documentId}/${a.fileId}`.localeCompare(`${b.documentId}/${b.fileId}`)));
type Condition = { op?: string; key?: string; value?: unknown; rules?: Condition[] };
function matches(condition: unknown, data: Record<string, unknown>): boolean {
  const rule = condition as Condition | null;
  if (!rule) return false;
  if (rule.op === "AND") return (rule.rules || []).every(child => matches(child, data));
  if (rule.op === "OR") return (rule.rules || []).some(child => matches(child, data));
  const value = rule.key ? data[rule.key] : undefined;
  if (value === undefined || value === null || typeof value === "string" && !value.trim()) return false;
  return rule.op === "EQ" ? value === rule.value : rule.op === "NE" && value !== rule.value;
}

export default function DraftPage() {
  const { id } = useParams<{ id: string }>();
  const { session, update } = useSession();
  const token = session?.token;
  const [draft, setDraft] = useState<Draft>();
  const [etag, setEtag] = useState<string | null>(null);
  const [ready, setReady] = useState(false);
  const [mounted, setMounted] = useState(false);
  const [dirty, setDirty] = useState(false);
  const [busy, setBusy] = useState(false);
  const [reloading, setReloading] = useState(false);
  const [message, setMessage] = useState("Đang tải hồ sơ…");
  const [messageError, setMessageError] = useState(false);
  const [stale, setStale] = useState(false);
  const [submitUncertain, setSubmitUncertain] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [documents, setDocuments] = useState<DocumentRule[] | null>();
  const [history, setHistory] = useState<HistoryEntry[]>([]);
  const [historyError, setHistoryError] = useState("");
  const [result, setResult] = useState<ApplicationResult | null>(null);
  const [resultLoading, setResultLoading] = useState(false);
  const [resultError, setResultError] = useState("");
  const [resultReload, setResultReload] = useState(0);
  const [selectedFiles, setSelectedFiles] = useState<AttachedFile[]>([]);
  const [fileErrors, setFileErrors] = useState<Record<string, string>>({});
  const [uploadingId, setUploadingId] = useState<string | null>(null);
  const [downloadingId, setDownloadingId] = useState<string | null>(null);
  const host = useRef<HTMLDivElement>(null);
  const renderer = useRef<Renderer | null>(null);
  const saved = useRef("{}");
  const savedFiles = useRef("[]");
  const filesRef = useRef<AttachedFile[]>([]);
  const fileBusyRef = useRef(false);
  const dirtyRef = useRef(false);
  const backGuardRef = useRef(false);
  const busyRef = useRef(false);
  const url = "/api/v1/applications/" + encodeURIComponent(id);

  const hasUnsaved = useCallback(() =>
    (renderer.current !== null && JSON.stringify(renderer.current.submission.data) !== saved.current)
      || fileKeys(filesRef.current) !== savedFiles.current, []);

  const markDirty = useCallback((value: boolean) => {
    if (value && !backGuardRef.current) {
      window.history.pushState({ ...window.history.state, draftBackGuard: id }, "", window.location.href);
      backGuardRef.current = true;
    }
    dirtyRef.current = value;
    setDirty(value);
  }, [id]);

  const load = useCallback(async (force = false) => {
    if (!token || busyRef.current && !force) return false;
    setMessage("Đang tải hồ sơ…"); setMessageError(false);
    try {
      const result = await request<Draft>(url, token);
      const attached = result.body.files || [];
      filesRef.current = attached; savedFiles.current = fileKeys(attached);
      setSelectedFiles(attached); setDocuments(result.body.documents);
      setFileErrors({});
      setDraft(result.body); setEtag(result.etag); setStale(false); setSubmitUncertain(false);
      setHistoryError("");
      if (result.body.status === "SUPPLEMENT_REQUIRED" || result.body.status === "RESUBMITTED") {
        try { setHistory((await request<HistoryEntry[]>(url + "/history", token)).body); }
        catch (error) {
          setHistory([]); setHistoryError("Không tải được lý do yêu cầu bổ sung. Hãy tải lại hồ sơ.");
          if ((error as HttpError).status === 401) update(null);
        }
      } else setHistory([]);
      markDirty(false); setMessage(""); return true;
    } catch (error) {
      setMessage(errorText(error)); setMessageError(true);
      if (host.current) host.current.inert = false;
      setReloading(false);
      if ((error as HttpError).status === 401) update(null);
      return false;
    }
  }, [token, url, update, markDirty]);

  useEffect(() => { if (token) void load(); }, [token, load]);

  useEffect(() => {
    if (!token || (draft?.status !== "APPROVED" && draft?.status !== "REJECTED")) {
      setResult(null); setResultError(""); setResultLoading(false);
      return;
    }
    const controller = new AbortController();
    setResult(null); setResultError(""); setResultLoading(true);
    request<ApplicationResult>(url + "/result", token, { signal: controller.signal })
      .then(response => { if (!controller.signal.aborted) setResult(response.body); })
      .catch(error => {
        if (controller.signal.aborted) return;
        const status = (error as HttpError).status;
        if (status === 401) update(null);
        setResultError(status === 403 ? "Bạn không có quyền xem kết quả xử lý." :
          status === 404 ? "Không tìm thấy kết quả xử lý của hồ sơ này." :
            status === 401 ? "Phiên đăng nhập đã hết hạn." : "Không tải được kết quả xử lý. Vui lòng thử lại.");
      })
      .finally(() => { if (!controller.signal.aborted) setResultLoading(false); });
    return () => controller.abort();
  }, [draft, token, url, update, resultReload]);

  useEffect(() => {
    if (!ready || !draft || !host.current) return;
    const element = document.createElement("div");
    host.current.replaceChildren(element);
    let active = true;
    let instance: Renderer | null = null;
    let destroyed = false;
    const destroyInstance = () => {
      if (!instance || destroyed) return;
      destroyed = true;
      if (renderer.current === instance) renderer.current = null;
      instance.destroy();
    };
    const renderFailure = (message: string) => {
      if (active) { setMessage(message); setMessageError(true); setMounted(false); setReloading(false); }
    };
    const schema = structuredClone(draft.schemaJson);
    for (const component of schema.components) if (component.type === "datagrid") component.initEmpty = !component.validate?.minLength;
    const runtime = (window as unknown as { Formio?: Formio }).Formio;
    if (typeof runtime?.createForm !== "function") renderFailure("Không thể khởi tạo Form.io. Vui lòng tải lại trang.");
    else try {
      runtime.createForm(element, schema, { noEval: true, readOnly: draft.status !== "DRAFT" && draft.status !== "SUPPLEMENT_REQUIRED", language: "vi", i18n: { vi: { "Add Another": "Thêm dòng", "Add Another Row": "Thêm dòng", required: "Cần nhập {{field}}." } } })
        .then(async created => {
          instance = created;
          if (!active) { destroyInstance(); return; }
          await created.setSubmission({ data: draft.data || {} });
          if (!active) { destroyInstance(); return; }
          renderer.current = created;
          saved.current = JSON.stringify(created.submission.data);
          markDirty(hasUnsaved()); setMounted(true);
          if (host.current) host.current.inert = false;
          setReloading(false);
          created.on("change", () => { if (active) markDirty(hasUnsaved()); });
        })
        .catch(() => {
          destroyInstance();
          renderFailure("Không thể hiển thị biểu mẫu của hồ sơ. Vui lòng tải lại trang.");
        });
    } catch { renderFailure("Không thể khởi tạo Form.io. Vui lòng tải lại trang."); }
    return () => { active = false; destroyInstance(); setMounted(false); element.remove(); };
  }, [draft, ready, markDirty, hasUnsaved]);

  useEffect(() => {
    if (window.history.state?.draftBackGuard === id) backGuardRef.current = true;
    const beforeUnload = (event: BeforeUnloadEvent) => { if (dirtyRef.current) { event.preventDefault(); event.returnValue = ""; } };
    const navigate = (event: MouseEvent) => {
      if (!hasUnsaved()) return;
      const target = event.target as Element;
      const link = target.closest("a[href]") as HTMLAnchorElement | null;
      if (link?.hasAttribute("download")) return;
      const logout = target.closest(
        "button.dk-sidebar-logout,button.dk-topbar-logout,button.profile-logout,button[title='Đăng xuất'],button[aria-label='Đăng xuất']"
      );
      if (event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
      if ((!link || link.pathname === location.pathname && !link.hash) && !logout) return;
      if (!window.confirm("Bạn có thay đổi chưa lưu. Bạn có muốn rời khỏi trang không?")) { event.preventDefault(); event.stopPropagation(); }
      else markDirty(false);
    };
    const back = (event: PopStateEvent) => {
      if (!backGuardRef.current || window.location.pathname !== `/applications/${id}`) return;
      backGuardRef.current = false;
      event.stopImmediatePropagation();
      if (hasUnsaved() && !window.confirm("Bạn có thay đổi chưa lưu. Bạn có muốn rời khỏi trang không?")) {
        window.history.pushState({ ...window.history.state, draftBackGuard: id }, "", window.location.href);
        backGuardRef.current = true;
        return;
      }
      markDirty(false);
      window.history.back();
    };
    window.addEventListener("beforeunload", beforeUnload);
    document.addEventListener("click", navigate, true);
    window.addEventListener("popstate", back, true);
    return () => { window.removeEventListener("beforeunload", beforeUnload); document.removeEventListener("click", navigate, true); window.removeEventListener("popstate", back, true); };
  }, [id, markDirty, hasUnsaved]);

  async function persistDraft(data: Record<string, unknown>, filesSnapshot: AttachedFile[], match: string) {
    const snapshot = JSON.stringify(data);
    const result = await request<Draft>(url + "/draft", token!, { method: "PUT", headers: { "If-Match": match },
      signal: AbortSignal.timeout(60000),
      body: JSON.stringify({ data, files: filesSnapshot.map(file => ({ documentId: file.documentId, fileId: file.fileId })) }) });
    if (!result.etag) throw new Error("Không nhận được phiên bản hồ sơ sau khi lưu. Hãy tải lại hồ sơ.");
    setEtag(result.etag);
    saved.current = snapshot;
    savedFiles.current = fileKeys(filesSnapshot);
    markDirty(hasUnsaved());
    return result.etag;
  }

  async function save() {
    if (!draft || !token || !etag || !renderer.current || busyRef.current || fileBusyRef.current || stale || submitUncertain || reloading) return;
    busyRef.current = true; setBusy(true); setMessage(""); setMessageError(false);
    try {
      await persistDraft(renderer.current.submission.data, [...filesRef.current], etag);
      setMessage("Đã lưu bản nháp.");
    } catch (error) {
      if ((error as HttpError).status === 412 || (error as { body?: { code?: string } }).body?.code === "NOT_EDITABLE") setStale(true);
      if ((error as HttpError).status === 401) update(null);
      setMessage(errorText(error)); setMessageError(true);
    } finally { busyRef.current = false; setBusy(false); }
  }

  async function submit() {
    const instance = renderer.current;
    const resubmit = draft?.status === "SUPPLEMENT_REQUIRED";
    if (!draft?.allowedActions?.includes(resubmit ? "RESUBMIT" : "SUBMIT") ||
      (draft.status !== "DRAFT" && !resubmit) || !token || !etag ||
      !instance || busyRef.current || fileBusyRef.current || stale || submitUncertain || reloading) return;
    const data = instance.submission.data;
    if (!instance.checkValidity(data, true)) {
      setMessage("Vui lòng kiểm tra các trường được đánh dấu trong biểu mẫu."); setMessageError(true); return;
    }
    if (!documents) {
      setMessage("Chưa tải được cấu hình giấy tờ của hồ sơ. Hãy tải lại trước khi nộp."); setMessageError(true); return;
    }
    for (const document of documents) {
      const files = filesRef.current.filter(file => file.documentId === document.id);
      const required = document.mode === "REQUIRED" || document.mode === "CONDITIONAL" && matches(document.conditionJson, data);
      if ((required || files.length > 0) && files.length < document.minFiles) {
        setMessage(`Cần ít nhất ${document.minFiles} file cho giấy tờ “${document.label}”.`); setMessageError(true); return;
      }
      if (files.length > document.maxFiles || files.some(file =>
        !document.allowedFormats.includes(file.mediaType) || file.sizeBytes > document.maxFileSize)) {
        setMessage(`Kiểm tra lại số lượng, định dạng và dung lượng của “${document.label}”.`); setMessageError(true); return;
      }
    }
    if (!window.confirm(resubmit ? "Bạn xác nhận nộp lại hồ sơ bổ sung? Sau khi nộp lại, bản này sẽ không thể chỉnh sửa." :
      "Bạn xác nhận nộp hồ sơ? Sau khi nộp, bản này sẽ không thể chỉnh sửa.")) return;
    busyRef.current = true; setBusy(true); setSubmitting(true); setMessage(""); setMessageError(false);
    if (host.current) host.current.inert = true;
    let postStarted = false;
    let submitted = false;
    let uncertain = false;
    try {
      let currentEtag = etag;
      if (hasUnsaved()) currentEtag = await persistDraft(data, [...filesRef.current], currentEtag);
      postStarted = true;
      const result = await request<SubmitResult>(url + (resubmit ? "/resubmit" : "/submit"), token, { method: "POST",
        headers: { "If-Match": currentEtag }, signal: AbortSignal.timeout(60000) });
      if (result.body.status !== (resubmit ? "RESUBMITTED" : "SUBMITTED"))
        throw new Error("Phản hồi nộp hồ sơ không đúng trạng thái. Hãy tải lại hồ sơ.");
      submitted = true;
      if (await load(true)) setMessage(`${resubmit ? "Đã nộp lại" : "Đã nộp"} hồ sơ. Lần nộp ${result.body.round}.`);
      else {
        uncertain = true; setSubmitUncertain(true); setMessageError(true);
        if (host.current) host.current.inert = true;
        setMessage("Đã gửi yêu cầu nộp nhưng chưa tải lại được hồ sơ. Hãy tải lại để kiểm tra trạng thái.");
      }
    } catch (error) {
      const status = (error as HttpError).status;
      if (status === 401) update(null);
      if (status === 412 || status === 409) setStale(true);
      if (postStarted && ![401, 409, 412, 422].includes(status || 0)) {
        uncertain = true; setSubmitUncertain(true);
        setMessage("Chưa xác nhận được kết quả nộp. Hãy tải lại hồ sơ để kiểm tra trạng thái trước khi thao tác tiếp.");
      } else setMessage(errorText(error));
      setMessageError(true);
    } finally {
      busyRef.current = false; setBusy(false); setSubmitting(false);
      if (!submitted && !uncertain && host.current) host.current.inert = false;
    }
  }

  function reload() {
    if (reloading || busyRef.current || fileBusyRef.current) return;

    if (
      hasUnsaved() &&
      !window.confirm("Tải lại sẽ bỏ thay đổi chưa lưu. Bạn có muốn tiếp tục không?")
    ) return;

    setReloading(true);
    if (host.current) host.current.inert = true;
    void load().then(ok => { if (!ok && submitUncertain && host.current) host.current.inert = true; });
  }

  function removeFile(fileId: string) {
    if ((draft?.status !== "DRAFT" && draft?.status !== "SUPPLEMENT_REQUIRED") || busyRef.current || fileBusyRef.current || reloading || stale || submitUncertain) return;
    const next = filesRef.current.filter(file => file.fileId !== fileId);
    filesRef.current = next; setSelectedFiles(next); markDirty(hasUnsaved());
  }

  async function uploadFile(document: DocumentRule, file: File, replaceId?: string) {
    if (!token || !draft || (draft.status !== "DRAFT" && draft.status !== "SUPPLEMENT_REQUIRED") || busyRef.current || fileBusyRef.current || reloading || stale || submitUncertain) return;
    const extension = file.name.toLowerCase().split(".").at(-1);
    const mediaType = extension === "pdf" ? "application/pdf" : extension === "jpg" || extension === "jpeg"
      ? "image/jpeg" : extension === "png" ? "image/png" : "";
    const error = !document.allowedFormats.includes(mediaType) ? "Định dạng file không được phép." :
      file.size === 0 ? "File không được để trống." :
        file.size > document.maxFileSize ? "File vượt dung lượng cho phép." :
          !replaceId && filesRef.current.filter(item => item.documentId === document.id).length >= document.maxFiles
            ? "Đã đạt số file tối đa." : "";
    if (error) { setFileErrors(previous => ({ ...previous, [document.id]: error })); return; }
    fileBusyRef.current = true; setUploadingId(document.id);
    setFileErrors(previous => ({ ...previous, [document.id]: "" }));
    try {
      const body = new FormData();
      body.set("documentId", document.id); body.set("file", file);
      const response = await fetch(url + "/files", {
        method: "POST", headers: { Authorization: `Bearer ${token}` }, body,
        signal: AbortSignal.timeout(80000),
      });
      const uploaded = await response.json().catch(() => ({})) as UploadedFile & { message?: string };
      if (!response.ok) throw Object.assign(new Error(uploaded.message || `HTTP ${response.status}`),
        { status: response.status, body: uploaded });
      if (uploaded.state !== "READY" || !uploaded.fileId) throw new Error("File chưa sẵn sàng. Vui lòng kiểm tra lại trước khi lưu.");
      const attached = { documentId: document.id, fileId: uploaded.fileId,
        originalName: uploaded.originalName, mediaType: uploaded.mediaType,
        sizeBytes: uploaded.sizeBytes, sha256: uploaded.sha256 };
      const next = replaceId ? filesRef.current.map(item => item.fileId === replaceId ? attached : item)
        : [...filesRef.current, attached];
      filesRef.current = next; setSelectedFiles(next); markDirty(hasUnsaved());
    } catch (cause) {
      const message = cause instanceof Error && cause.message.startsWith("File chưa sẵn sàng")
        ? cause.message : errorText(cause);
      setFileErrors(previous => ({ ...previous, [document.id]: message }));
      if ((cause as HttpError).status === 401) update(null);
    } finally { fileBusyRef.current = false; setUploadingId(null); }
  }

  async function downloadFile(file: AttachedFile) {
    if (!token || fileBusyRef.current || busyRef.current || reloading) return;
    fileBusyRef.current = true; setDownloadingId(file.fileId);
    setMessage("");
    try {
      const response = await fetch(url + "/files/" + encodeURIComponent(file.fileId) + "/content",
        { headers: { Authorization: `Bearer ${token}` }, signal: AbortSignal.timeout(60000) });
      if (!response.ok) {
        const body = await response.json().catch(() => ({}));
        throw Object.assign(new Error(body.message || `HTTP ${response.status}`), { status: response.status, body });
      }
      const objectUrl = URL.createObjectURL(await response.blob());
      const link = document.createElement("a");
      link.href = objectUrl; link.download = file.originalName; document.body.appendChild(link);
      link.click(); link.remove();
      window.setTimeout(() => URL.revokeObjectURL(objectUrl), 60000);
    } catch (cause) {
      setMessage(errorText(cause));
      if ((cause as HttpError).status === 401) update(null);
    } finally { fileBusyRef.current = false; setDownloadingId(null); }
  }

  preinit("/formio.css", { as: "style" });
  return <div className="draft-editor">
    <Script src="/formio.js" onReady={() => setReady(true)} onError={() => {
      setMessage("Không tải được Form.io. Vui lòng tải lại trang."); setMessageError(true);
    }} />
    <Link href="/applications">← Hồ sơ của tôi</Link>
    <div className="draft-heading"><div><h1>{draft?.procedureName || "Hồ sơ"}</h1>{draft && <p>{draft.code} · Biểu mẫu phiên bản {draft.revisionNo} · {{ DRAFT: "Bản nháp", SUBMITTED: "Đã nộp", SUPPLEMENT_REQUIRED: "Cần bổ sung", RESUBMITTED: "Đã nộp lại", APPROVED: "Đã phê duyệt", REJECTED: "Đã từ chối" }[draft.status] || draft.status}</p>}</div></div>
    {message && <p role={messageError || stale || submitUncertain ? "alert" : "status"} className="draft-message">{message}</p>}
    {(stale || submitUncertain) && <button type="button" onClick={reload} disabled={reloading || busy}>{reloading ? "Đang tải lại…" : "Tải lại hồ sơ"}</button>}
    {draft && <><div className="draft-renderer" ref={host} />
      {historyError && <p role="alert" className="draft-message">{historyError}</p>}
      {(draft.status === "SUPPLEMENT_REQUIRED" || draft.status === "RESUBMITTED") && history.filter(entry => entry.action === "SUPPLEMENT" && entry.reason).slice(-1).map(entry =>
        <section className="draft-supplement" key={entry.appVersion} aria-label="Yêu cầu bổ sung">
          <h2>Lý do yêu cầu bổ sung</h2><p>{entry.reason}</p>
        </section>)}
      <Documents documents={documents} files={selectedFiles} submitted={["SUBMITTED", "RECEIVED", "UNDER_REVIEW", "RESUBMITTED", "APPROVED", "REJECTED"].includes(draft.status)} editable={(draft.status === "DRAFT" || draft.status === "SUPPLEMENT_REQUIRED") && !stale && !submitUncertain && !reloading}
        busy={busy || reloading || uploadingId !== null || downloadingId !== null} uploadingId={uploadingId} errors={fileErrors}
        onUpload={uploadFile} onRemove={removeFile} onDownload={downloadFile} />
      {(draft.status === "APPROVED" || draft.status === "REJECTED") && <section className="draft-result" aria-label="Kết quả xử lý">
        <h2>Kết quả xử lý hồ sơ</h2>
        {resultLoading && <p role="status">Đang tải kết quả xử lý…</p>}
        {resultError && <p role="alert">{resultError} <button type="button" onClick={() => setResultReload(value => value + 1)}>Thử lại</button></p>}
        {result && <><p className="draft-result-decision">{result.decision === "APPROVED" ? "Đã phê duyệt" : "Đã từ chối"}</p>
          <div className="draft-result-message"><b>{result.decision === "APPROVED" ? "Nội dung phê duyệt" : "Lý do từ chối"}</b><p>{result.message}</p></div>
          <dl><div><dt>Ngày xử lý</dt><dd>{new Date(result.decidedAt).toLocaleString("vi-VN")}</dd></div>
            <div><dt>Mã kết quả</dt><dd>{result.id}</dd></div>
            <div><dt>Tham chiếu bản nộp</dt><dd>{result.submissionId}</dd></div>
            <div><dt>Mã cán bộ xử lý</dt><dd>{result.decidedBy}</dd></div></dl></>}
      </section>}
      {(draft.status === "DRAFT" || draft.status === "SUPPLEMENT_REQUIRED") && <div className="draft-toolbar"><button type="button" onClick={save} disabled={!mounted || !etag || busy || uploadingId !== null || downloadingId !== null || stale || submitUncertain || reloading}>{busy && !submitting ? "Đang lưu…" : "Lưu bản nháp"}</button>
        {draft.allowedActions?.includes(draft.status === "SUPPLEMENT_REQUIRED" ? "RESUBMIT" : "SUBMIT") && <button type="button" className="draft-submit" onClick={submit} disabled={!mounted || !etag || busy || uploadingId !== null || downloadingId !== null || stale || submitUncertain || reloading}>{submitting ? "Đang nộp…" : draft.status === "SUPPLEMENT_REQUIRED" ? "Nộp lại hồ sơ" : "Nộp hồ sơ"}</button>}
        <span>{dirty ? "Có thay đổi chưa lưu" : "Đã đồng bộ"}</span></div>}
      {(draft.status === "SUBMITTED" || draft.status === "RESUBMITTED") && <p role="status" className="draft-submitted">{draft.status === "RESUBMITTED" ? "Đã nộp lại" : "Đã nộp"} hồ sơ · Lần nộp {draft.latestRound}. Thông tin và giấy tờ bên trên được hiển thị ở chế độ chỉ đọc.</p>}
      {!(["DRAFT", "SUPPLEMENT_REQUIRED", "SUBMITTED", "RESUBMITTED"].includes(draft.status)) && <p role="status">Hồ sơ đã kết thúc xử lý. Thông tin và giấy tờ được hiển thị ở chế độ chỉ đọc.</p>}
    </>}
  </div>;
}
