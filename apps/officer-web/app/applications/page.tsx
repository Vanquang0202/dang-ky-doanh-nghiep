"use client";

import { useEffect, useState, type FormEvent } from "react";
import Link from "next/link";
import { useSession } from "../../../../libs/portal/session";
import { ApiError, dateLabel, request, statusLabel, type Page } from "./api";
import "./style.css";

type Filters = { code: string; enterpriseName: string; procedureCode: string; status: string };
const empty: Filters = { code: "", enterpriseName: "", procedureCode: "", status: "" };
const statuses = ["SUBMITTED", "RECEIVED", "UNDER_REVIEW", "SUPPLEMENT_REQUIRED",
  "RESUBMITTED", "APPROVED", "REJECTED"];

export default function ApplicationsPage() {
  const { session, update } = useSession();
  const [queue, setQueue] = useState<"waiting" | "mine">("waiting");
  const [filters, setFilters] = useState<Filters>(empty);
  const [applied, setApplied] = useState<Filters>(empty);
  const [cursors, setCursors] = useState<(string | null)[]>([null]);
  const [pageIndex, setPageIndex] = useState(0);
  const [reload, setReload] = useState(0);
  const [page, setPage] = useState<Page | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const token = session?.token;
  const allowed = session?.user.roles.includes("OFFICER") ?? false;
  const cursor = cursors[pageIndex];

  useEffect(() => {
    if (!token || !allowed) return;
    const controller = new AbortController();
    const params = new URLSearchParams({ queue, limit: "20" });
    for (const [key, value] of Object.entries(applied)) if (value.trim()) params.set(key, value.trim());
    if (cursor) params.set("cursor", cursor);
    setLoading(true); setError(""); setPage(null);
    request<Page>("/applications?" + params, token, controller.signal)
      .then(data => { if (!controller.signal.aborted) setPage(data); })
      .catch(cause => {
        if (controller.signal.aborted) return;
        if (cause instanceof ApiError && cause.status === 401) update(null);
        setError(cause instanceof ApiError ? cause.message : "Không kết nối được dịch vụ hồ sơ.");
      })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [token, allowed, queue, applied, cursor, reload, update]);

  if (!session) return null;
  if (!allowed) return <div className="officer-applications"><p role="alert">Bạn không có quyền xem hồ sơ.</p></div>;

  const resetPage = () => { setCursors([null]); setPageIndex(0); };
  const apply = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault(); resetPage(); setApplied({ ...filters }); setReload(value => value + 1);
  };

  return <div className="officer-applications">
    <div className="oa-heading"><div><h1>Quản lý hồ sơ</h1><p>Tra cứu hồ sơ đã nộp theo phạm vi xử lý của bạn.</p></div></div>
    <div className="oa-tabs" role="tablist" aria-label="Nhóm hồ sơ">
      <button role="tab" aria-selected={queue === "waiting"} className={queue === "waiting" ? "active" : ""}
        onClick={() => { setQueue("waiting"); resetPage(); }}>Hàng chờ</button>
      <button role="tab" aria-selected={queue === "mine"} className={queue === "mine" ? "active" : ""}
        onClick={() => { setQueue("mine"); resetPage(); }}>Hồ sơ của tôi</button>
    </div>
    <form className="oa-filters" onSubmit={apply}>
      <label>Mã hồ sơ<input value={filters.code} onChange={event => setFilters({ ...filters, code: event.target.value })} placeholder="Nhập mã hồ sơ" /></label>
      <label>Tên doanh nghiệp<input value={filters.enterpriseName} onChange={event => setFilters({ ...filters, enterpriseName: event.target.value })} placeholder="Nhập đầu tên doanh nghiệp" /></label>
      <label>Mã thủ tục<input value={filters.procedureCode} onChange={event => setFilters({ ...filters, procedureCode: event.target.value })} placeholder="Ví dụ: P01" /></label>
      <label>Trạng thái<select value={filters.status} onChange={event => setFilters({ ...filters, status: event.target.value })}>
        <option value="">Tất cả</option>{statuses.map(value => <option key={value} value={value}>{statusLabel(value)}</option>)}
      </select></label>
      <div className="oa-filter-actions"><button type="submit">Tìm kiếm</button>
        <button type="button" className="oa-secondary" onClick={() => { setFilters(empty); setApplied(empty); resetPage(); setReload(value => value + 1); }}>Xóa lọc</button></div>
    </form>
    {loading && <p role="status">Đang tải hồ sơ…</p>}
    {error && <div role="alert" className="oa-error">{error} <button type="button" onClick={() => setReload(value => value + 1)}>Thử lại</button></div>}
    {!loading && !error && page && <>
      <div className="oa-table-wrap"><table><thead><tr><th>Mã hồ sơ</th><th>Doanh nghiệp</th><th>Thủ tục</th><th>Trạng thái</th><th>Lần nộp</th><th>Cập nhật</th><th>Thao tác</th></tr></thead>
        <tbody>{page.items.map(item => <tr key={item.id}>
          <td><b>{item.code}</b></td><td>{item.enterpriseName || "Chưa có tên"}</td>
          <td><span className="oa-code">{item.procedureCode}</span> {item.procedureName}</td>
          <td><span className="oa-status">{statusLabel(item.status)}</span></td>
          <td>{item.latestRound || "—"}</td><td>{dateLabel(item.updatedAt)}</td>
          <td><Link href={"/applications/" + item.id}>Xem chi tiết</Link></td>
        </tr>)}</tbody></table></div>
      {page.items.length === 0 && <p className="oa-empty">Không có hồ sơ phù hợp.</p>}
      <div className="oa-pagination"><span>Trang {pageIndex + 1}</span>
        <button className="oa-secondary" disabled={pageIndex === 0} onClick={() => setPageIndex(pageIndex - 1)}>Trang trước</button>
        <button className="oa-secondary" disabled={!page.nextCursor} onClick={() => {
          if (!page.nextCursor) return;
          setCursors(cursors.slice(0, pageIndex + 1).concat(page.nextCursor)); setPageIndex(pageIndex + 1);
        }}>Trang sau</button></div>
    </>}
  </div>;
}
