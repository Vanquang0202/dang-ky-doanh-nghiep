"use client";
import {useEffect,useRef,useState} from "react";
import type {Field} from "./types";
const titles = {
  textfield: "Văn bản",
  number: "Số",
  select: "Danh sách",
  datagrid: "Bảng lặp",
};

export default function Settings({
  field,
  save,
  cancel,
}: {
  field: Field;
  save: (field: Field) => string | void;
  cancel: () => void;
}) {
  const dialog = useRef<HTMLDialogElement>(null);
  const [error, setError] = useState("");

  const numeric = field.type === "number";

  const bounds = numeric
    ? (["min", "max"] as const)
    : (["minLength", "maxLength"] as const);

  const unit = numeric
    ? "Giá trị"
    : field.type === "datagrid"
      ? "Số dòng"
      : "Số ký tự";

  useEffect(() => {
    dialog.current?.showModal();
  }, []);

  return (
    <dialog ref={dialog} onCancel={cancel}>
      <h2>Cấu hình trường · {titles[field.type]}</h2>

      <form
        onSubmit={event => {
          event.preventDefault();
          setError("");

          const data = new FormData(event.currentTarget);

          const text = (key: string) =>
            String(data.get(key) ?? "").trim();

          const next: Field = {
            ...field,
            label: text("label"),
            key: text("key"),
            validate: {
              required: data.has("required"),
            },
          };

          if (field.type !== "select") {
            for (const key of bounds) {
              if (text(key)) {
                const value = Number(text(key));

                if (!Number.isFinite(value)) {
                  return setError("Giới hạn không hợp lệ.");
                }

                next.validate![key] = value;
              }
            }

            const min = next.validate![bounds[0]];
            const max = next.validate![bounds[1]];

            if (
              typeof min === "number" &&
              typeof max === "number" &&
              min > max
            ) {
              return setError(
                "Giá trị tối thiểu không được lớn hơn tối đa."
              );
            }
          }

          if (field.type === "select") {
            const values = text("options")
              .split("\n")
              .filter(line => line.trim())
              .map(line => {
                const [value, label] = line
                  .split("|")
                  .map(s => s.trim());

                return {
                  value,
                  label: label || value,
                };
              });

            if (!values.length || values.some(v => !v.value)) {
              return setError("Cần ít nhất một lựa chọn hợp lệ.");
            }

            if (
              new Set(values.map(v => v.value)).size !== values.length
            ) {
              return setError("Mã lựa chọn không được trùng nhau.");
            }

            next.dataSrc = "values";
            next.widget = "html5";
            next.data = { values };
          }

          if (
            !next.label ||
            !/^[A-Za-z][A-Za-z0-9_]{0,63}$/.test(next.key) ||
            /[<>]|\{\{|\}\}|:\/\//.test(
              next.label + text("options")
            ) ||
            [
              "constructor",
              "prototype",
              "toString",
              "valueOf",
              "hasOwnProperty",
            ].includes(next.key)
          ) {
            return setError("Nhãn hoặc mã trường không hợp lệ.");
          }

          const message = save(next);

          if (message) setError(message);
        }}
      >
        <label>
          Nhãn trường
          <input
            name="label"
            required
            maxLength={500}
            defaultValue={field.label}
          />
        </label>

        <label>
          Mã trường
          <input
            name="key"
            required
            pattern="[A-Za-z][A-Za-z0-9_]{0,63}"
            defaultValue={field.key}
          />
        </label>

        <label className="fb-checkbox">
          <input
            name="required"
            type="checkbox"
            defaultChecked={field.validate?.required}
          />
          Bắt buộc
        </label>

        {field.type === "select" ? (
          <label>
            Lựa chọn (mỗi dòng ghi mã|nhãn)
            <textarea
              name="options"
              required
              rows={5}
              placeholder={"YES|Có\nNO|Không"}
              defaultValue={field.data?.values
                .map(x => x.value + "|" + x.label)
                .join("\n")}
            />
          </label>
        ) : (
          <div className="pair">
            {bounds.map((key, i) => (
              <label key={key}>
                {unit} {i ? "tối đa" : "tối thiểu"}

                <input
                  type="number"
                  name={key}
                  step={numeric ? "any" : 1}
                  min={numeric ? undefined : 0}
                  max={field.type === "datagrid" ? 100 : undefined}
                  defaultValue={field.validate?.[key]}
                />
              </label>
            ))}
          </div>
        )}

        {error && <p role="alert">{error}</p>}

        <div className="toolbar">
          <button type="button" onClick={cancel}>
            Hủy
          </button>

          <button className="primary">
            Áp dụng
          </button>
        </div>
      </form>
    </dialog>
  );
}
