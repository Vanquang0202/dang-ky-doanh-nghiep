
"use client";

import Settings from "./FieldSettings";
import Script from "next/script";
import { useEffect, useRef, useState } from "react";
import type { Field, Schema } from "./types";

type Instance = {
  destroy: () => void;
};

type FormioWindow = Window & {
  Formio: {
    builder: (host: HTMLElement, schema: Schema, options: object) => Promise<Instance & { form:Schema; on:(event:string, fn:()=>void)=>void }>;
    createForm: (
      host: HTMLElement,
      form: Schema,
      options: object
    ) => Promise<Instance>;
  };
};

type Path = number[];

type Editing = {
  field: Field;
  path: Path;
  isNew: boolean;
};

const titles = {
  textfield: "Văn bản",
  number: "Số",
  select: "Danh sách",
  datagrid: "Bảng lặp",
};

const symbols = {
  textfield: "Aa",
  number: "123",
  select: "≡",
  datagrid: "▦",
};

const fieldTypes = Object.keys(titles) as Field["type"][];

const previewOptions = {
  noEval: true,
  language: "vi",
  i18n: {
    vi: {
      "Add Another": "Thêm dòng",
      "Add Another Row": "Thêm dòng",
      "Remove": "Xóa",
      "Submit": "Gửi",
    },
  },
};

function createField(type: Field["type"]): Field {
  const field: Field = {
    type,
    label: titles[type],
    key: type + crypto.randomUUID().replaceAll("-", "").slice(0, 8),
    input: true,
    validate: { required: false },
  };

  if (type === "datagrid") {
    field.components = [];
  }

  if (type === "select") {
    field.dataSrc = "values";
    field.widget = "html5";
    field.data = { values: [] };
  }

  return field;
}

function updateAt(
  fields: Field[],
  path: Path,
  update: (fields: Field[]) => Field[]
): Field[] {
  if (!path.length) return update(fields);

  const [index, ...rest] = path;

  return fields.map((field, i) =>
    i === index
      ? {
        ...field,
        components: updateAt(
          field.components || [],
          rest,
          update
        ),
      }
      : field
  );
}

function getAt(fields: Field[], path: Path): Field[] {
  let current = fields;

  for (const index of path) {
    current = current[index]?.components || [];
  }

  return current;
}

function Preview({ schema, reorder }: { schema: Schema; reorder?: (fields:Field[])=>void }) {
  const mount = useRef<HTMLDivElement>(null);
  const initial = useRef(schema);
  const apply = useRef(reorder);
  apply.current = reorder;
  const [ready, setReady] = useState(false);
  const [error, setError] = useState("");

  useEffect(() => {
    if (!ready || !mount.current) return;

    let active = true;
    let instance: Instance | undefined;

    const host = document.createElement("div");
    mount.current.replaceChildren(host);

    const io = (window as unknown as FormioWindow).Formio;

    const source = initial.current;
    const task = apply.current ? io.builder(host, structuredClone(source), {
      ...previewOptions, noDefaultSubmitButton:true, noNewEdit:true,
      builder:{basic:false,advanced:false,data:false,layout:false,premium:false}
    }).then(builder=>{
      const originals = new Map(source.components.flatMap(f=>[f,...(f.components || [])]).map(f=>[f.key,f]));
      builder.on("change",()=>{
        if (!active) return;
        const restore = (fields:Field[], nested=false):Field[] => fields.map(f=>{
          const old = originals.get(f.key);
          if (!old || (nested && old.type === "datagrid")) throw Error();
          return old.type === "datagrid" ? {...old,components:restore(f.components || [],true)} : old;
        });
        try {
          const fields = restore(builder.form.components);
          if (fields.reduce((n,f)=>n+1+(f.components?.length || 0),0) === originals.size) apply.current?.(fields);
        } catch {setError("Bảng lặp chỉ hỗ trợ một cấp.");}
      });
      return builder;
    }) : io.createForm(host, structuredClone(schema), previewOptions);
    task
      .then(form => {
        if (!active) {
          form.destroy();
          return;
        }

        instance = form;
      })
      .catch(() => {
        if (active) setError("Không thể mở biểu mẫu.");
      });

    return () => {
      active = false;
      instance?.destroy();
      host.remove();
    };
  }, [ready, schema]);

  return (
    <>
      <Script
        src="/formio.js"
        onReady={() => setReady(true)}
        onError={() => setError("Không tải được Form.io.")}
      />

      {error && <p role="alert">{error}</p>}

      {!ready && !error && <p>Đang tải biểu mẫu...</p>}

      <div className="io" ref={mount} />
    </>
  );
}

export default function Builder({
  schema,
  preview,
  change,
}: {
  schema: Schema;
  preview: boolean;
  change: (value: Schema) => void;
}) {
  const [editing, setEditing] = useState<Editing>();
  const [drag,setDrag] = useState(false);
  const [dragSchema,setDragSchema] = useState(schema);
  const [query,setQuery] = useState("");
  const needle = query.trim().toLocaleLowerCase("vi");
  const matches = (f: Field) => (f.key+" "+f.label).toLocaleLowerCase("vi").includes(needle);
  const [collapsed, setCollapsed] = useState<string[]>([]);

  function commit(components: Field[]) {
    change({
      ...schema,
      display: "form",
      components,
    });
  }

  function add(type: Field["type"], path: Path = []) {
    setEditing({
      field: createField(type),
      path,
      isNew: true,
    });
  }

  function edit(field: Field, path: Path) {
    setEditing({
      field: structuredClone(field),
      path,
      isNew: false,
    });
  }

  function save(field: Field): string | void {
    if (!editing) return;

    const parentPath = editing.isNew
      ? editing.path
      : editing.path.slice(0, -1);

    const index = editing.isNew
      ? -1
      : editing.path[editing.path.length - 1];

    const original = editing.isNew ? undefined : getAt(schema.components,parentPath)[index];
    const fields = schema.components.flatMap(f=>[f,...(f.components ?? [])]);
    if (fields.some(f=>f !== original && f.key === field.key)) return "Mã trường đã tồn tại trong biểu mẫu.";

    const next = updateAt(
      schema.components,
      parentPath,
      fields =>
        editing.isNew
          ? [...fields, field]
          : fields.map((item, i) =>
            i === index ? field : item
          )
    );

    commit(next);
    setEditing(undefined);
  }

  function remove(field: Field, path: Path) {
    const message =
      field.type === "datagrid"
        ? `Xóa "${field.label}" và toàn bộ trường con?`
        : `Xóa trường "${field.label}"?`;

    if (!window.confirm(message)) return;

    const index = path[path.length - 1];

    commit(
      updateAt(
        schema.components,
        path.slice(0, -1),
        fields => fields.filter((_, i) => i !== index)
      )
    );
  }

  function move(path: Path, direction: number) {
    const index = path[path.length - 1];
    const target = index + direction;

    commit(
      updateAt(
        schema.components,
        path.slice(0, -1),
        fields => {
          if (target < 0 || target >= fields.length) {
            return fields;
          }

          const next = [...fields];

          [next[index], next[target]] = [
            next[target],
            next[index],
          ];

          return next;
        }
      )
    );
  }

  function toggle(key: string) {
    setCollapsed(current =>
      current.includes(key)
        ? current.filter(item => item !== key)
        : [...current, key]
    );
  }

  function renderFields(fields: Field[], parent: Path = []) {
    return fields.map((field, index) => {
      const path = [...parent, index];
      const isGrid = field.type === "datagrid";
      if (needle && !matches(field) && !field.components?.some(matches) && !parent.length) return null;
      const isCollapsed = !needle && collapsed.includes(field.key);

      return (
        <div
          className={`fb-field ${isGrid ? "fb-grid-field" : ""}`}
          key={field.key}
        >
          <div className="fb-field-row">
            <span className="fb-order">
              {index + 1}
            </span>

            <span className="fb-symbol">
              {symbols[field.type]}
            </span>

            <div className="fb-field-info">
              <div className="fb-field-label">
                {field.label}

                {field.validate?.required && (
                  <span className="fb-required"> *</span>
                )}
              </div>

              <div className="fb-field-meta">
                {field.key} · {titles[field.type]}

                {isGrid &&
                  ` · ${field.components?.length || 0} trường con`}
              </div>
            </div>

            <div className="fb-actions">
              {isGrid && (
                <button
                  type="button"
                  title={isCollapsed ? "Mở rộng" : "Thu gọn"}
                  aria-expanded={!isCollapsed}
                  onClick={() => toggle(field.key)}
                >
                  {isCollapsed ? "▸" : "▾"}
                </button>
              )}

              <button
                type="button"
                title="Di chuyển lên"
                aria-label={`Di chuyển ${field.label} lên`}
                disabled={index === 0}
                onClick={() => move(path, -1)}
              >
                ↑
              </button>

              <button
                type="button"
                title="Di chuyển xuống"
                aria-label={`Di chuyển ${field.label} xuống`}
                disabled={index === fields.length - 1}
                onClick={() => move(path, 1)}
              >
                ↓
              </button>

              <button
                type="button"
                onClick={() => edit(field, path)}
              >
                Sửa
              </button>

              <button
                type="button"
                className="fb-delete"
                onClick={() => remove(field, path)}
              >
                Xóa
              </button>
            </div>
          </div>

          {isGrid && !isCollapsed && (
            <div className="fb-children">
              {!field.components?.length && (
                <p className="fb-empty">
                  Bảng chưa có trường con.
                </p>
              )}

              {renderFields(field.components || [], path)}

              <div className="fb-child-add">
                <span>Thêm trường con:</span>

                {fieldTypes
                  .filter(type => type !== "datagrid")
                  .map(type => (
                    <button
                      type="button"
                      key={type}
                      onClick={() => add(type, path)}
                    >
                      + {titles[type]}
                    </button>
                  ))}
              </div>
            </div>
          )}
        </div>
      );
    });
  }

  if (preview) {
    return <Preview schema={schema} />;
  }

  return (
    <div className="fb-builder">
      <aside className="fb-palette">
        <button onClick={()=>{setDragSchema(schema);setDrag(!drag)}}>{drag ? "Về danh sách trường" : "Sắp xếp bằng kéo thả"}</button>
        <h3>Thành phần</h3>

        <p>Chọn loại trường cần thêm.</p>

        {fieldTypes.map(type => (
          <button
            type="button"
            className="fb-palette-item"
            key={type}
            onClick={() => add(type)}
          >
            <span className="fb-symbol">
              {symbols[type]}
            </span>

            <span>{titles[type]}</span>

            <span className="fb-plus">+</span>
          </button>
        ))}

        <div className="fb-hint">
          Dùng nút ↑ ↓ để thay đổi thứ tự các trường.
        </div>
      </aside>

      <section className="fb-canvas">
        <div className="fb-canvas-header">
          <h3>Danh sách trường</h3>

          <span>
            {schema.components.length} trường
          </span>
        </div>

        <input type="search" aria-label="Tìm trường" placeholder="Tìm theo nhãn hoặc mã trường" value={query} onChange={e=>setQuery(e.target.value)}/>
        {drag ? <div className="native-order"><Preview schema={dragSchema} reorder={commit}/></div> : <div className="fb-field-list">
          {!schema.components.length && (
            <div className="fb-empty">
              Biểu mẫu chưa có trường dữ liệu.
              <br />
              Chọn thành phần bên trái để bắt đầu.
            </div>
          )}

          {renderFields(schema.components)}
        </div>}
      </section>

      {editing && (
        <Settings
          field={editing.field}
          save={save}
          cancel={() => setEditing(undefined)}
        />
      )}
    </div>
  );
}
