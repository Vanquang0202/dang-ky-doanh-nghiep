export type Summary = {
  id: string; code: string; procedureCode: string; procedureName: string;
  enterpriseName: string | null; status: string; version: number;
  latestRound: number; updatedAt: string;
};

export type Page = { items: Summary[]; nextCursor: string | null };
export type AttachedFile = {
  documentId: string; documentLabel: string; fileId: string;
  originalName: string; mediaType: string; sizeBytes: number; sha256: string;
};
export type Detail = {
  application: Summary; schemaId: string; revisionNo: number; sourceRef: string | null;
  schemaJson: { components: Record<string, unknown>[] } | null;
  documents: unknown[] | null;
  submission: { id: string; round: number; submittedBy: string; submittedAt: string;
    data: Record<string, unknown> } | null;
  files: AttachedFile[];
};
export type ActionResult = { status: "RECEIVED" | "UNDER_REVIEW" | "SUPPLEMENT_REQUIRED" | "APPROVED" | "REJECTED"; version: number };

export class ApiError extends Error {
  constructor(readonly status: number, message: string) { super(message); }
}

export async function requestWithEtag<T>(path: string, token: string,
  options: { signal?: AbortSignal; method?: "GET" | "POST"; etag?: string;
    body?: { reason: string } | { message: string } } = {}
): Promise<{ data: T; etag: string | null }> {
  const response = await fetch("/api/v1" + path, {
    method: options.method || "GET",
    headers: { Authorization: "Bearer " + token,
      ...(options.etag ? { "If-Match": options.etag } : {}),
      ...(options.body ? { "Content-Type": "application/json" } : {}) },
    ...(options.body ? { body: JSON.stringify(options.body) } : {}),
    cache: "no-store", signal: options.signal,
  });
  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    throw new ApiError(response.status, body.message || {
      401: "Phiên đăng nhập đã hết hạn.", 403: "Bạn không có quyền xem hồ sơ này.",
      404: "Không tìm thấy hồ sơ.", 503: "Không kết nối được dịch vụ hồ sơ.",
    }[response.status] || "Không tải được dữ liệu hồ sơ.");
  }
  return { data: await response.json() as T, etag: response.headers.get("ETag") };
}

export async function request<T>(path: string, token: string, signal?: AbortSignal): Promise<T> {
  return (await requestWithEtag<T>(path, token, { signal })).data;
}

const statusNames: Record<string, string> = {
  SUBMITTED: "Chờ tiếp nhận", RECEIVED: "Đã tiếp nhận", UNDER_REVIEW: "Đang xét duyệt",
  SUPPLEMENT_REQUIRED: "Yêu cầu bổ sung", RESUBMITTED: "Đã nộp bổ sung",
  APPROVED: "Đã duyệt", REJECTED: "Từ chối",
};
export const statusLabel = (status: string) => statusNames[status] || status;

export const dateLabel = (value: string) => new Date(value).toLocaleString("vi-VN");
