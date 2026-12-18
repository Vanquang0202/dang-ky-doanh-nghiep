import type { DocumentRule, Item } from "./types";

type Props = { types: Item[]; rules: DocumentRule[]; change: (rules: DocumentRule[]) => void };

const formats: Record<string,string> = {"application/pdf":"PDF","image/jpeg":"JPG","image/png":"PNG"};
export function documentErrors(doc: DocumentRule) {
  return {
    label: !doc.label.trim() && "Nhập tên hiển thị.",
    source: !doc.sourceRef.trim() && "Nhập căn cứ giấy tờ.",
    min: (!Number.isInteger(doc.minFiles) || doc.minFiles < (doc.mode === "OPTIONAL" ? 0 : 1)) && "Kiểm tra số file tối thiểu.",
    max: (!Number.isInteger(doc.maxFiles) || doc.maxFiles < Math.max(1,doc.minFiles)) && "Số file tối đa phải từ 1 và ít nhất bằng số tối thiểu.",
    size: (!Number.isSafeInteger(doc.maxFileSize) || doc.maxFileSize < 1) && "Dung lượng phải lớn hơn 0.",
    format: !doc.allowedFormats.length && "Chọn ít nhất một định dạng."
  };
}
export function Documents({ types, rules, change }: Props) {
  const available = types.filter(t => !rules.some(rule => rule.typeId === t.id));
  function add() {
    const type = available[0];
    change([...rules, {
      typeId: type.id, label: type.name, sourceRef: "Thử nghiệm kỹ thuật",
      mode: "OPTIONAL", minFiles: 0, maxFiles: 1, maxFileSize: 5242880,
      allowedFormats: ["application/pdf"], conditionJson: null
    }]);
  }

  return <div className="document-panel">
    <div className="toolbar"><h2>Giấy tờ cần nộp</h2>
      <button disabled={!available.length} onClick={add}>Thêm giấy tờ</button></div>
    {!rules.length && <p>Phiên bản này chưa có giấy tờ.</p>}
    {rules.map((doc, index) => {
      const errors = documentErrors(doc);
      const patch = (value: Partial<DocumentRule>) =>
        change(rules.map((item, i) => index === i ? { ...item, ...value } : item));
      return <div className="document-line" key={doc.typeId}>
        <div className="document-heading"><strong>{types.find(t => t.id === doc.typeId)?.name}</strong>
          <button className="remove" onClick={() => change(rules.filter((_, i) => i !== index))}>Xóa giấy tờ</button>
        </div>
        <div className="pair">
          <label>Loại giấy tờ<select value={doc.typeId} onChange={event => {
            const type = types.find(t => t.id === event.target.value)!;
            patch({ typeId: type.id, label: type.name });
          }}>
            {types.filter(t => t.id === doc.typeId || available.includes(t)).map(t =>
              <option value={t.id} key={t.id}>{t.name}</option>)}
          </select></label>
          <label>Tên hiển thị<input value={doc.label} onChange={e => patch({ label: e.target.value })} />{errors.label}</label>
          <label>Chế độ<select value={doc.mode} onChange={e => {
            const mode = e.target.value as DocumentRule["mode"];
            patch({
              mode, minFiles: mode === "OPTIONAL" ? 0 : 1, conditionJson: mode === "CONDITIONAL"
                ? { op: "EQ", key: "", value: "" } : null
            });
          }}>
            <option value="OPTIONAL">Không bắt buộc</option>
            <option value="REQUIRED">Bắt buộc</option>
            <option value="CONDITIONAL">Theo điều kiện</option>
          </select></label>
          <label>Căn cứ giấy tờ<input value={doc.sourceRef} onChange={e => patch({ sourceRef: e.target.value })} />{errors.source}</label>
        </div>
        {doc.mode === "CONDITIONAL" && <label>Điều kiện JSON (EQ, NE hoặc nhóm AND, OR)
          <textarea rows={3} value={typeof doc.conditionJson === "string" ? doc.conditionJson : JSON.stringify(doc.conditionJson)}
            onChange={e => patch({ conditionJson: e.target.value })} />
        </label>}
        <div className="limits">
          <label>File tối thiểu<input
            type="number"
            min={doc.mode === "OPTIONAL" ? 0 : 1}
            max={doc.maxFiles}
            disabled={doc.mode === "OPTIONAL"}
            value={doc.minFiles}
            onChange={e => patch({
              minFiles: Number(e.target.value)
            })}
          />{errors.min}</label>
          <label>File tối đa<input type="number" min={1} value={doc.maxFiles}
            onChange={e => patch({ maxFiles: Number(e.target.value) })} />{errors.max}</label>
          <label>Dung lượng mỗi file (MB)<input type="number" min="0" step="any" value={doc.maxFileSize / 1048576}
            onChange={e=>patch({maxFileSize:Math.round(Number(e.target.value)*1048576)})}/>{errors.size}</label>
          <fieldset className="format-options"><legend>Định dạng</legend>{Array.from(new Set([...Object.keys(formats),...doc.allowedFormats])).map(mime=><label key={mime}><input type="checkbox" checked={doc.allowedFormats.includes(mime)} onChange={e=>patch({allowedFormats:e.target.checked?[...doc.allowedFormats,mime]:doc.allowedFormats.filter(v=>v!==mime)})}/> {formats[mime] || mime}</label>)}{errors.format}</fieldset>

        </div>
      </div>;
    })}
  </div>;
}
