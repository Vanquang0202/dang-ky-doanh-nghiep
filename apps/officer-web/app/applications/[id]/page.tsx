"use client";

import { useEffect, useRef, useState } from "react";
import Link from "next/link";
import Script from "next/script";
import { preinit } from "react-dom";
import { useParams } from "next/navigation";
import { useSession } from "../../../../../libs/portal/session";
import { ApiError, dateLabel, requestWithEtag, statusLabel,
  type ActionResult, type AttachedFile, type Detail } from "../api";
import "../style.css";

type Renderer = { destroy: () => void; setSubmission: (value: { data: Record<string, unknown> }) => Promise<unknown> };
type Runtime = { createForm: (element: HTMLElement, schema: object, options: object) => Promise<Renderer> };

export default function ApplicationDetailPage() {
  const { id } = useParams<{ id: string }>();
  const { session, update } = useSession();
  const token = session?.token;
  const allowed = session?.user.roles.includes("OFFICER") ?? false;
  const [detail, setDetail] = useState<Detail | null>(null);
  const [etag, setEtag] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [actionError, setActionError] = useState("");
  const [success, setSuccess] = useState("");
  const [busy, setBusy] = useState(false);
  const [reason, setReason] = useState("");
  const [reasonError, setReasonError] = useState("");
  const [decision, setDecision] = useState<"approve" | "reject" | null>(null);
  const [decisionText, setDecisionText] = useState("");
  const [decisionError, setDecisionError] = useState("");
  const [needsReload, setNeedsReload] = useState(false);
  const [reload, setReload] = useState(0);
  const [ready, setReady] = useState(false);
  const [renderError, setRenderError] = useState("");
  const [downloadError, setDownloadError] = useState("");
  const [downloading, setDownloading] = useState<string | null>(null);
  const host = useRef<HTMLDivElement>(null);
  const busyRef = useRef(false);

  useEffect(() => {
    if (!token || !allowed) return;
    const controller = new AbortController();
    setLoading(true); setDetail(null); setEtag(null); setError("");
    requestWithEtag<Detail>("/applications/" + encodeURIComponent(id), token, { signal: controller.signal })
      .then(result => {
        if (controller.signal.aborted) return;
        setDetail(result.data); setEtag(result.etag); setNeedsReload(!result.etag);
      })
      .catch(cause => {
        if (controller.signal.aborted) return;
        if (cause instanceof ApiError && cause.status === 401) update(null);
        setError(cause instanceof ApiError ? cause.message : "Không kết nối được dịch vụ hồ sơ.");
      })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [id, token, allowed, update, reload]);

  async function transition(action: "receive" | "review" | "supplement" | "approve" | "reject") {
    if (!token || !detail || !etag || busyRef.current || needsReload || loading) return;
    const trimmedReason = reason.trim();
    if (action === "supplement" && (!trimmedReason || trimmedReason.length > 2000)) {
      setReasonError("Lý do bổ sung phải từ 1 đến 2000 ký tự."); return;
    }
    const trimmedDecision = decisionText.trim();
    if ((action === "approve" || action === "reject") && !trimmedDecision) {
      setDecisionError(action === "approve" ? "Cần nhập nội dung phê duyệt." : "Cần nhập lý do từ chối."); return;
    }
    const expected = action === "receive" ? "RECEIVED" :
      action === "review" ? "UNDER_REVIEW" : action === "supplement" ? "SUPPLEMENT_REQUIRED" :
        action === "approve" ? "APPROVED" : "REJECTED";
    if (!window.confirm(action === "receive" ? "Bạn có chắc muốn tiếp nhận hồ sơ này?" :
      action === "review" ? "Bạn có chắc muốn bắt đầu xét duyệt hồ sơ này?" :
        action === "supplement" ? "Bạn có chắc muốn yêu cầu người dân bổ sung hồ sơ?" :
          action === "approve" ? "Bạn có chắc muốn phê duyệt hồ sơ này?" :
            "Bạn có chắc muốn từ chối hồ sơ này?")) return;
    busyRef.current = true; setBusy(true); setActionError(""); setSuccess("");
    try {
      const result = await requestWithEtag<ActionResult>(
        "/applications/" + encodeURIComponent(id) + "/" + action, token,
        { method: "POST", etag, signal: AbortSignal.timeout(15000),
          ...(action === "supplement" ? { body: { reason: trimmedReason } } :
            action === "approve" ? { body: { message: trimmedDecision } } :
              action === "reject" ? { body: { reason: trimmedDecision } } : {}) });
      if (result.data.status !== expected || result.etag !== `"${result.data.version}"`)
        throw new Error("Phản hồi chưa xác định được kết quả. Hãy tải lại hồ sơ.");
      setNeedsReload(true);
      if (action === "supplement") { setReason(""); setReasonError(""); }
      if (action === "approve" || action === "reject") {
        setDecision(null); setDecisionText(""); setDecisionError("");
      }
      setSuccess(action === "receive" ? "Đã tiếp nhận hồ sơ." :
        action === "review" ? "Đã bắt đầu xét duyệt hồ sơ." :
          action === "supplement" ? "Đã yêu cầu bổ sung hồ sơ." :
            action === "approve" ? "Đã phê duyệt hồ sơ." : "Đã từ chối hồ sơ.");
      setReload(value => value + 1);
    } catch (cause) {
      if (cause instanceof ApiError && cause.status === 401) update(null);
      const invalidInput = (action === "supplement" || action === "approve" || action === "reject") &&
        cause instanceof ApiError && cause.status === 400;
      setNeedsReload(!invalidInput);
      const message = cause instanceof ApiError ? cause.message :
        "Chưa xác định được kết quả thao tác do mất kết nối.";
      setActionError(message + (invalidInput ? "" :
        " Tải lại hồ sơ trước khi thao tác tiếp."));
    } finally { busyRef.current = false; setBusy(false); }
  }

  useEffect(() => {
    if (!ready || !detail?.schemaJson || !detail.submission || !host.current) return;
    let active = true;
    let renderer: Renderer | null = null;
    const element = document.createElement("div");
    host.current.replaceChildren(element);
    setRenderError("");
    const runtime = (window as unknown as { Formio?: Runtime }).Formio;
    if (typeof runtime?.createForm !== "function") {
      setRenderError("Không tải được Form.io. Hãy tải lại trang.");
      return () => { active = false; element.remove(); };
    }
    try {
      runtime.createForm(element, structuredClone(detail.schemaJson), { noEval: true, readOnly: true,
        language: "vi", i18n: { vi: { "Add Another": "Thêm dòng", "Add Another Row": "Thêm dòng" } } })
        .then(async instance => {
          if (!active) { instance.destroy(); return; }
          renderer = instance;
          await instance.setSubmission({ data: detail.submission!.data || {} });
        })
        .catch(() => { if (active) setRenderError("Không hiển thị được dữ liệu biểu mẫu."); });
    } catch {
      setRenderError("Không khởi tạo được Form.io.");
    }
    return () => { active = false; renderer?.destroy(); element.remove(); };
  }, [ready, detail]);

  async function download(file: AttachedFile) {
    if (!token || !detail?.submission || downloading) return;
    setDownloading(file.fileId); setDownloadError("");
    try {
      const path = `/api/v1/applications/${encodeURIComponent(id)}/submissions/${detail.submission.round}/files/${file.fileId}/content`;
      const response = await fetch(path, { headers: { Authorization: "Bearer " + token }, cache: "no-store" });
      if (!response.ok) {
        if (response.status === 401) update(null);
        const body = await response.json().catch(() => ({}));
        throw new ApiError(response.status, body.message || (response.status === 404
          ? "File không còn trong lần nộp này." : "Không tải được file."));
      }
      const url = URL.createObjectURL(await response.blob());
      const link = document.createElement("a");
      link.href = url; link.download = file.originalName; link.click();
      window.setTimeout(() => URL.revokeObjectURL(url), 30000);
    } catch (cause) {
      setDownloadError(cause instanceof ApiError ? cause.message : "Không kết nối được dịch vụ file.");
    } finally { setDownloading(null); }
  }

  preinit("/formio.css", { as: "style" });
  if (!session) return null;
  if (!allowed) return <div className="officer-applications"><p role="alert">Bạn không có quyền xem hồ sơ.</p></div>;

  const app = detail?.application;
  const nextAction: "receive" | "review" | "supplement" | null = app?.status === "SUBMITTED" ? "receive" :
    app?.status === "RECEIVED" || app?.status === "RESUBMITTED" ? "review" :
      app?.status === "UNDER_REVIEW" ? "supplement" : null;
  return <div className="officer-applications">
    <Script src="/formio.js" onReady={() => setReady(true)} onError={() => setRenderError("Không tải được Form.io.")} />
    <div className="oa-heading"><div><Link href="/applications">← Danh sách hồ sơ</Link>
      <h1>{app ? `Hồ sơ ${app.code}` : "Chi tiết hồ sơ"}</h1>
      {app && <p>{app.procedureCode} · {app.procedureName}</p>}</div></div>
    {loading && <p role="status">Đang tải hồ sơ…</p>}
    {error && <div role="alert" className="oa-error">{error} <button type="button" className="oa-secondary"
      onClick={() => setReload(value => value + 1)}>Tải lại hồ sơ</button></div>}
    {detail && <>
      <div className="oa-metadata">
        <div><span>Doanh nghiệp</span><b>{app?.enterpriseName || "Chưa có tên"}</b></div>
        <div><span>Trạng thái</span><b>{statusLabel(app!.status)}</b></div>
        <div><span>Lần nộp</span><b>{app!.latestRound || "—"}</b></div>
        <div><span>Cập nhật</span><b>{dateLabel(app!.updatedAt)}</b></div>
      </div>
      {success && <p role="status" className="oa-success">{success}</p>}
      {actionError && <p role="alert" className="oa-error">{actionError}</p>}
      {nextAction &&
        <div className="oa-actions">
          {nextAction === "supplement" && !decision && <div className="oa-reason">
            <label htmlFor="supplement-reason">Lý do yêu cầu bổ sung</label>
            <textarea id="supplement-reason" value={reason} maxLength={2000} rows={4}
              disabled={busy || loading || needsReload || !etag}
              aria-invalid={!!reasonError} aria-describedby={reasonError ? "supplement-reason-error" : undefined}
              onChange={event => { setReason(event.target.value); setReasonError(""); }} />
            <span>{reason.length}/2000 ký tự</span>
            {reasonError && <span id="supplement-reason-error" role="alert">{reasonError}</span>}
          </div>}
          <button type="button" disabled={busy || loading || needsReload || !etag}
            className={nextAction === "supplement" ? "oa-secondary" : undefined}
            onClick={() => { if (decision) { setDecision(null); setDecisionError(""); setActionError(""); }
              else void transition(nextAction); }}>{busy && !decision ? "Đang xử lý…" :
              nextAction === "receive" ? "Tiếp nhận" :
                nextAction === "review" ? app?.status === "RESUBMITTED" ? "Xét duyệt lại" : "Bắt đầu xét duyệt" :
                  "Yêu cầu bổ sung"}</button>
          {nextAction === "supplement" && <>
            <button type="button" disabled={busy || loading || needsReload || !etag}
              onClick={() => { setDecision("approve"); setDecisionText(""); setDecisionError(""); setActionError(""); }}>Phê duyệt</button>
            <button type="button" className="oa-danger" disabled={busy || loading || needsReload || !etag}
              onClick={() => { setDecision("reject"); setDecisionText(""); setDecisionError(""); setActionError(""); }}>Từ chối</button>
            {decision && <div className="oa-reason">
              <label htmlFor="decision-text">{decision === "approve" ? "Nội dung phê duyệt" : "Lý do từ chối"}</label>
              <textarea id="decision-text" value={decisionText} rows={4} disabled={busy || loading || needsReload || !etag}
                aria-invalid={!!decisionError} aria-describedby={decisionError ? "decision-error" : undefined}
                onChange={event => { setDecisionText(event.target.value); setDecisionError(""); setActionError(""); }} />
              {decisionError && <span id="decision-error" role="alert">{decisionError}</span>}
              <div className="oa-decision-buttons">
                <button type="button" className={decision === "reject" ? "oa-danger" : undefined}
                  disabled={busy || loading || needsReload || !etag}
                  onClick={() => void transition(decision)}>{busy ? "Đang xử lý…" :
                    decision === "approve" ? "Xác nhận phê duyệt" : "Xác nhận từ chối"}</button>
                <button type="button" className="oa-secondary" disabled={busy}
                  onClick={() => { setDecision(null); setDecisionError(""); }}>Hủy</button>
              </div>
            </div>}
          </>}
          {(needsReload || !etag) && <span>Cần tải lại dữ liệu và ETag trước khi thao tác.</span>}
          {needsReload && <button type="button" className="oa-secondary" disabled={busy}
            onClick={() => { setActionError(""); setReload(value => value + 1); }}>Tải lại hồ sơ</button>}
        </div>}
      {!detail.submission || !detail.schemaJson ?
        <div className="oa-empty" role="status">Hồ sơ đang ở hàng chờ. Nội dung bản nộp chỉ hiển thị sau khi hồ sơ được giao xử lý.</div> : <>
          <div className="oa-section"><h2>Thông tin đã nộp</h2>
            <p>Biểu mẫu phiên bản {detail.revisionNo}, lần nộp {detail.submission.round} ngày {dateLabel(detail.submission.submittedAt)}.</p>
            {renderError && <p role="alert">{renderError}</p>}
            <fieldset className="oa-readonly" disabled><div className="io oa-renderer" ref={host} /></fieldset>
          </div>
          <div className="oa-section"><h2>Giấy tờ đã nộp</h2>
            {downloadError && <p role="alert">{downloadError}</p>}
            {detail.files.length === 0 ? <p>Không có giấy tờ trong lần nộp này.</p> :
              <ul className="oa-files">{detail.files.map(file => <li key={file.fileId}>
                <div><b>{file.documentLabel}</b><span>{file.originalName} · {(file.sizeBytes / 1048576).toFixed(2)} MB</span></div>
                <button type="button" className="oa-secondary" disabled={downloading !== null}
                  onClick={() => void download(file)}>{downloading === file.fileId ? "Đang tải…" : "Tải xuống"}</button>
              </li>)}</ul>}
          </div>
        </>}
    </>}
  </div>;
}
