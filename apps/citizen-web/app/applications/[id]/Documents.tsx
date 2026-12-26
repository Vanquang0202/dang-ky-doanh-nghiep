import { AttachedFile, DocumentRule } from "../api";

type Props = {
  documents: DocumentRule[] | null | undefined;
  files: AttachedFile[];
  editable: boolean;
  submitted: boolean;
  busy: boolean;
  uploadingId: string | null;
  errors: Record<string, string>;
  onUpload: (document: DocumentRule, file: File, replaceId?: string) => void;
  onRemove: (fileId: string) => void;
  onDownload: (file: AttachedFile) => void;
};

const formatName: Record<string, string> = {
  "application/pdf": "PDF", "image/jpeg": "JPG", "image/png": "PNG",
};
const fileSize = (bytes: number) => bytes < 1024 ? `${bytes} B` : bytes < 1048576
  ? `${(bytes / 1024).toLocaleString("vi-VN", { minimumFractionDigits: 1, maximumFractionDigits: 1 })} KB`
  : `${(bytes / 1048576).toLocaleString("vi-VN", { maximumFractionDigits: 2 })} MB`;
const fileTypes = (document: DocumentRule) => document.allowedFormats.map(type => formatName[type] || type).join(", ");

export default function Documents({ documents, files, editable, submitted, busy, uploadingId, errors,
  onUpload, onRemove, onDownload }: Props) {
  return <section className="draft-documents" aria-label="Giấy tờ đính kèm">
    <div className="draft-documents-heading"><h2>Giấy tờ đính kèm</h2>
      <p>{submitted ? "Giấy tờ của lần nộp hiện tại. Bạn có thể tải file về để xem." :
        "File tải lên chỉ được gắn vào hồ sơ khi bạn nhấn Lưu bản nháp."}</p></div>
    {documents === undefined && <p role="status">Đang tải cấu hình giấy tờ…</p>}
    {documents === null && <p role="alert">Chưa tải được cấu hình giấy tờ của phiên bản biểu mẫu này. Bạn vẫn có thể xem và tải file đã gắn.</p>}
    {documents?.length === 0 && <p>Phiên bản biểu mẫu này chưa cấu hình giấy tờ.</p>}
    {documents?.map(document => {
      const selected = files.filter(file => file.documentId === document.id);
      const locked = busy || uploadingId !== null;
      return <div className="draft-document" key={document.id} data-document-id={document.id}>
        <div className="draft-document-heading"><h3>{document.label}</h3>
          <span className="draft-document-mode">{document.mode === "REQUIRED" ? "Bắt buộc" :
            document.mode === "OPTIONAL" ? "Không bắt buộc" : "Theo điều kiện"}</span></div>
        <p className="draft-document-rule">{fileTypes(document)} · Tối đa {fileSize(document.maxFileSize)}/file ·
          {" "}{selected.length}/{document.maxFiles} file đã chọn
          {document.minFiles > 0 && ` · Cần ít nhất ${document.minFiles} file khi nộp hồ sơ`}</p>
        {document.mode === "CONDITIONAL" && <p className="draft-document-note">Yêu cầu giấy tờ này tùy theo thông tin trong biểu mẫu.</p>}
        {editable && document.mode !== "OPTIONAL" && <p className="draft-document-note">Có thể lưu nháp khi chưa đủ giấy tờ; hệ thống sẽ kiểm tra khi nộp hồ sơ.</p>}
        {selected.length > 0 && <ul className="draft-file-list">{selected.map(file => <li key={file.fileId}>
          <span className="draft-file-name">{file.originalName}<small>{fileSize(file.sizeBytes)} · Sẵn sàng</small></span>
          <div className="draft-file-actions"><button type="button" disabled={busy} onClick={() => onDownload(file)}>Tải xuống</button>
            {editable && <><label className={`draft-file-picker${locked ? " is-disabled" : ""}`}>Thay thế
              <input type="file" accept={document.allowedFormats.join(",")} disabled={locked}
                aria-label={`Thay thế ${file.originalName}`}
                onChange={event => { const next = event.target.files?.[0]; event.target.value = ""; if (next) onUpload(document, next, file.fileId); }} />
            </label><button type="button" className="draft-file-remove" disabled={locked} onClick={() => onRemove(file.fileId)}>Bỏ liên kết</button></>}
          </div></li>)}</ul>}
        {editable && <label className={`draft-file-picker draft-file-add${locked || selected.length >= document.maxFiles ? " is-disabled" : ""}`}>
          Thêm file
          <input type="file" accept={document.allowedFormats.join(",")}
            aria-label={`Thêm file ${document.label}`} disabled={locked || selected.length >= document.maxFiles}
            onChange={event => { const next = event.target.files?.[0]; event.target.value = ""; if (next) onUpload(document, next); }} />
        </label>}
        {uploadingId === document.id && <p role="status">Đang tải file lên…</p>}
        {errors[document.id] && <p role="alert" className="draft-file-error">{errors[document.id]}</p>}
      </div>;
    })}
    {(documents === null || documents === undefined) && files.length > 0 && <ul className="draft-file-list">{files.map(file => <li key={file.fileId}>
      <span className="draft-file-name">{file.originalName}<small>{fileSize(file.sizeBytes)} · Sẵn sàng</small></span>
      <button type="button" disabled={busy} onClick={() => onDownload(file)}>Tải xuống</button>
    </li>)}</ul>}
  </section>;
}
