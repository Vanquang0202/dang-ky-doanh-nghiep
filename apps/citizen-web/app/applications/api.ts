export type DocumentRule = {
  id: string; label: string; mode: "REQUIRED" | "OPTIONAL" | "CONDITIONAL";
  conditionJson: unknown; minFiles: number; maxFiles: number; maxFileSize: number;
  allowedFormats: string[];
};
export type AttachedFile = {
  documentId: string; fileId: string; originalName: string;
  mediaType: string; sizeBytes: number; sha256: string;
};
export type UploadedFile = Omit<AttachedFile, "documentId"> & { state: string };
export type Draft = {
  id: string; code: string; procedureCode: string; procedureName: string;
  schemaId: string; revisionNo: number; enterpriseName: string | null;
  status: string; version: number; latestRound: number | null;
  allowedActions: string[]; updatedAt: string;
  schemaJson: { display: string; components: Array<{ type: string; validate?: { minLength?: number }; initEmpty?: boolean }> };
  data: Record<string, unknown>; files: AttachedFile[]; documents: DocumentRule[];
};

export type Summary = Pick<Draft, "id" | "code" | "procedureName" | "enterpriseName" | "status" | "updatedAt">;
export type Page = { items: Summary[]; nextCursor: string | null };
export type SubmitResult = { status: "SUBMITTED" | "RESUBMITTED"; version: number; round: number; submissionId: string };
export type HistoryEntry = { submissionId: string | null; action: string; fromStatus: string | null;
  toStatus: string; reason: string | null; occurredAt: string; appVersion: number };
export type ApplicationResult = { id: string; submissionId: string; decision: "APPROVED" | "REJECTED";
  message: string; decidedBy: string; decidedAt: string };
export type ApiError = { code?: string; message?: string; errors?: Array<{ path: string; message: string }> };

export async function request<T>(url: string, token: string, options: RequestInit = {}): Promise<{ body: T; etag: string | null }> {
  const response = await fetch(url, {
    ...options,
    cache: "no-store",
    headers: { Authorization: `Bearer ${token}`, ...(options.body ? { "Content-Type": "application/json" } : {}), ...options.headers },
  });
  const body = await response.json().catch(() => ({}));
  if (!response.ok) throw Object.assign(new Error(body.message || `HTTP ${response.status}`), { status: response.status, body: body as ApiError });
  return { body: body as T, etag: response.headers.get("ETag") };
}

export function errorText(error: unknown): string {
  const issue = error as { status?: number; body?: ApiError };
  if (issue.status === 401) return "Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.";
  if (issue.status === 404) return "Không tìm thấy hồ sơ hoặc bạn không có quyền truy cập.";
  if (issue.status === 412) return "Hồ sơ đã được cập nhật ở nơi khác. Vui lòng tải lại trước khi lưu.";
  if (issue.status === 409) return issue.body?.message || "Biểu mẫu hoặc trạng thái hồ sơ đã thay đổi.";
  if (issue.status === 422) return issue.body?.errors?.map(e => `${e.path}: ${e.message}`).join("\n") || issue.body?.message || "Dữ liệu nháp không hợp lệ.";
  return issue.body?.message || "Không kết nối được dịch vụ. Vui lòng thử lại.";
}
