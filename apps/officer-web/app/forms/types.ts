export type Item = { id: string; code: string; name: string };
export type Revision = { id: string; revisionNo: number; version: number; state: string };
export type Field = {
  type: "textfield" | "number" | "select" | "datagrid";
  label: string;
  key: string;
  input: boolean;
  validate?: { required?: boolean; min?: number; max?: number; minLength?: number; maxLength?: number };
  components?: Field[];
  dataSrc?: "values";
  widget?: "html5";
  data?: { values: { label: string; value: string }[] };
};
export type Schema = { display: "form"; components: Field[] };
export type DocumentRule = {
  typeId: string;
  label: string;
  mode: "REQUIRED" | "OPTIONAL" | "CONDITIONAL";
  conditionJson: unknown;
  minFiles: number;
  maxFiles: number;
  maxFileSize: number;
  allowedFormats: string[];
  sourceRef: string;
};
export type Detail = Revision & { schemaJson: Schema; documents: DocumentRule[]; sourceRef: string };
