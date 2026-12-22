"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { useParams } from "next/navigation";
import Link from "next/link";
import Script from "next/script";
import { preinit } from "react-dom";
import { useSession } from "../../../../../libs/portal/session";
import { Draft, request, errorText } from "../api";
import "../style.css";

type Renderer = { destroy: () => void; submission: { data: Record<string, unknown> }; setSubmission: (value: { data: Record<string, unknown> }) => Promise<unknown>; on: (event: string, handler: () => void) => void };
type Formio = { createForm: (element: HTMLElement, schema: object, options: object) => Promise<Renderer> };
type HttpError = { status?: number };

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
  const [stale, setStale] = useState(false);
  const host = useRef<HTMLDivElement>(null);
  const renderer = useRef<Renderer | null>(null);
  const saved = useRef("{}");
  const dirtyRef = useRef(false);
  const backGuardRef = useRef(false);
  const busyRef = useRef(false);
  const url = "/api/v1/applications/" + encodeURIComponent(id);

  const markDirty = useCallback((value: boolean) => {
    if (value && !backGuardRef.current) {
      window.history.pushState({ ...window.history.state, draftBackGuard: id }, "", window.location.href);
      backGuardRef.current = true;
    }
    dirtyRef.current = value;
    setDirty(value);
  }, [id]);

  const load = useCallback(async () => {
    if (!token || busyRef.current) return;
    setMessage("Đang tải hồ sơ…");
    try {
      const result = await request<Draft>(url, token);
      setDraft(result.body); setEtag(result.etag); setStale(false); markDirty(false); setMessage("");
    } catch (error) {
      setMessage(errorText(error));
      if (host.current) host.current.inert = false;
      setReloading(false);
      if ((error as HttpError).status === 401) update(null);
    }
  }, [token, url, update, markDirty]);

  useEffect(() => { if (token) void load(); }, [token, load]);

  useEffect(() => {
    if (!ready || !draft || !host.current) return;
    const element = document.createElement("div");
    host.current.replaceChildren(element);
    let active = true;
    const schema = structuredClone(draft.schemaJson);
    for (const component of schema.components) if (component.type === "datagrid") component.initEmpty = !component.validate?.minLength;
    const runtime = (window as unknown as { Formio: Formio }).Formio;
    runtime.createForm(element, schema, { noEval: true, readOnly: draft.status !== "DRAFT", language: "vi", i18n: { vi: { "Add Another": "Thêm dòng", "Add Another Row": "Thêm dòng", required: "Cần nhập {{field}}." } } })
      .then(async instance => {
        if (!active) { instance.destroy(); return; }
        await instance.setSubmission({ data: draft.data || {} });
        if (!active) { instance.destroy(); return; }
        renderer.current = instance;
        saved.current = JSON.stringify(instance.submission.data);
        markDirty(false); setMounted(true);
        if (host.current) host.current.inert = false;
        setReloading(false);
        instance.on("change", () => { if (active) markDirty(JSON.stringify(instance.submission.data) !== saved.current); });
      })
      .catch(() => { if (active) { setMessage("Không thể hiển thị biểu mẫu của hồ sơ."); setReloading(false); } });
    return () => { active = false; renderer.current?.destroy(); renderer.current = null; setMounted(false); element.remove(); };
  }, [draft, ready, markDirty]);

  useEffect(() => {
    if (window.history.state?.draftBackGuard === id) backGuardRef.current = true;
    const beforeUnload = (event: BeforeUnloadEvent) => { if (dirtyRef.current) { event.preventDefault(); event.returnValue = ""; } };
    const navigate = (event: MouseEvent) => {
      const hasUnsavedChanges = renderer.current
        ? JSON.stringify(renderer.current.submission.data) !== saved.current
        : dirtyRef.current;

      if (!hasUnsavedChanges) return;
      const target = event.target as Element;
      const link = target.closest("a[href]") as HTMLAnchorElement | null;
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
      const hasUnsavedChanges = renderer.current
        ? JSON.stringify(renderer.current.submission.data) !== saved.current
        : dirtyRef.current;
      if (hasUnsavedChanges && !window.confirm("Bạn có thay đổi chưa lưu. Bạn có muốn rời khỏi trang không?")) {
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
  }, [id, markDirty]);

  async function save() {
    if (!draft || !token || !etag || !renderer.current || busyRef.current || stale || reloading) return;
    const data = renderer.current.submission.data;
    const snapshot = JSON.stringify(data);
    busyRef.current = true; setBusy(true); setMessage("");
    try {
      const result = await request<Draft>(url + "/draft", token, { method: "PUT", headers: { "If-Match": etag }, body: JSON.stringify({ data, files: [] }) });
      setEtag(result.etag);
      // A field can change while the request is in flight; keep those edits dirty.
      saved.current = snapshot;
      markDirty(JSON.stringify(renderer.current?.submission.data) !== snapshot);
      setMessage("Đã lưu bản nháp.");
    } catch (error) {
      if ((error as HttpError).status === 412 || (error as { body?: { code?: string } }).body?.code === "NOT_EDITABLE") setStale(true);
      if ((error as HttpError).status === 401) update(null);
      setMessage(errorText(error));
    } finally { busyRef.current = false; setBusy(false); }
  }

  function reload() {
    if (reloading || busyRef.current) return;

    const hasUnsavedChanges = renderer.current
      ? JSON.stringify(renderer.current.submission.data) !== saved.current
      : dirtyRef.current;

    if (
      hasUnsavedChanges &&
      !window.confirm("Tải lại sẽ bỏ thay đổi chưa lưu. Bạn có muốn tiếp tục không?")
    ) return;

    setReloading(true);
    if (host.current) host.current.inert = true;
    void load();
  }

  preinit("/formio.css", { as: "style" });
  return <div className="draft-editor">
    <Script src="/formio.js" onReady={() => setReady(true)} onError={() => setMessage("Không tải được Form.io.")} />
    <Link href="/applications">← Hồ sơ của tôi</Link>
    <div className="draft-heading"><div><h1>{draft?.procedureName || "Hồ sơ"}</h1>{draft && <p>{draft.code} · Biểu mẫu phiên bản {draft.revisionNo} · {draft.status === "DRAFT" ? "Bản nháp" : draft.status}</p>}</div></div>
    {message && <p role={stale ? "alert" : "status"} className="draft-message">{message}</p>}
    {stale && <button type="button" onClick={reload} disabled={reloading}>{reloading ? "Đang tải lại…" : "Tải lại hồ sơ"}</button>}
    {draft && <><div className="draft-renderer" ref={host} />
      {draft.status === "DRAFT" && <div className="draft-toolbar"><button type="button" onClick={save} disabled={!mounted || busy || stale || reloading}>{busy ? "Đang lưu…" : "Lưu bản nháp"}</button><span>{dirty ? "Có thay đổi chưa lưu" : "Đã đồng bộ"}</span></div>}
      {draft.status !== "DRAFT" && <p role="status">Hồ sơ hiện không ở trạng thái cho phép chỉnh sửa.</p>}
    </>}
  </div>;
}
