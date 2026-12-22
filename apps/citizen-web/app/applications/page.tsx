"use client";

import { useEffect, useState } from "react";
import Link from "next/link";
import { useSession } from "../../../../libs/portal/session";
import { Page, request, errorText } from "./api";
import "./style.css";

const labels: Record<string, string> = { DRAFT: "Bản nháp", SUBMITTED: "Đã nộp", RECEIVED: "Đã tiếp nhận", UNDER_REVIEW: "Đang xử lý", SUPPLEMENT_REQUIRED: "Cần bổ sung", RESUBMITTED: "Đã nộp lại", APPROVED: "Đã duyệt", REJECTED: "Từ chối" };

export default function ApplicationsPage() {
  const { session, update } = useSession();
  const token = session?.token;
  const [status, setStatus] = useState("");
  const [cursor, setCursor] = useState<string | null>(null);
  const [previous, setPrevious] = useState<Array<string | null>>([]);
  const [page, setPage] = useState<Page>();
  const [message, setMessage] = useState("");
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    if (!token) return;
    const controller = new AbortController();
    const query = new URLSearchParams({ limit: "20" });
    if (status) query.set("status", status);
    if (cursor) query.set("cursor", cursor);
    setLoading(true); setMessage(""); setPage(undefined);
    request<Page>("/api/v1/applications?" + query.toString(), token, { signal: controller.signal })
      .then(({ body }) => setPage(body))
      .catch(error => { if (!controller.signal.aborted) { setPage(undefined); setMessage(errorText(error)); if (error.status === 401) update(null); } })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [token, status, cursor, update]);

  return <section className="draft-list">
    <div className="draft-heading"><div><h1>Hồ sơ của tôi</h1><p>Tiếp tục hồ sơ nháp và tra cứu hồ sơ đã tạo.</p></div><Link href="/#procedures">Chọn thủ tục</Link></div>
    <label>Trạng thái <select value={status} onChange={event => { setStatus(event.target.value); setCursor(null); setPrevious([]); }}>
      <option value="">Tất cả</option>{Object.entries(labels).map(([value, label]) => <option value={value} key={value}>{label}</option>)}
    </select></label>
    {message && <p role="alert">{message}</p>}
    {loading && <p role="status">Đang tải hồ sơ…</p>}
    {!loading && page && <><div className="draft-table-wrap"><table><thead><tr><th>Mã hồ sơ</th><th>Thủ tục</th><th>Tên doanh nghiệp</th><th>Trạng thái</th><th>Cập nhật</th><th></th></tr></thead>
      <tbody>{page.items.map(item => <tr key={item.id}><td>{item.code}</td><td>{item.procedureName}</td><td>{item.enterpriseName || "Chưa nhập"}</td><td>{labels[item.status] || item.status}</td><td>{new Date(item.updatedAt).toLocaleString("vi-VN")}</td><td><Link href={"/applications/" + item.id}>{item.status === "DRAFT" ? "Tiếp tục" : "Xem"}</Link></td></tr>)}</tbody></table></div>
      {!page.items.length && <p>Không có hồ sơ ở trạng thái này.</p>}
      <div className="draft-pagination"><button disabled={!previous.length} onClick={() => { setCursor(previous.at(-1) ?? null); setPrevious(previous.slice(0, -1)); }}>Trang trước</button><button disabled={!page.nextCursor} onClick={() => { setPrevious([...previous, cursor]); setCursor(page.nextCursor); }}>Trang sau</button></div>
    </>}
  </section>;
}
