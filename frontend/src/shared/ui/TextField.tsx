import { useId, type ComponentProps } from "react";

type Props = ComponentProps<"input"> & {
  label: string;
  hint?: string | undefined;
  error?: string | undefined;
};

export function TextField({
  label,
  hint,
  error,
  id,
  "aria-describedby": describedBy,
  ...props
}: Props) {
  const generatedId = useId();
  const inputId = id ?? generatedId;
  const description = [
    describedBy,
    hint ? `${inputId}-hint` : "",
    error ? `${inputId}-error` : "",
  ]
    .filter(Boolean)
    .join(" ");
  return (
    <div className="field">
      <label htmlFor={inputId}>{label}</label>
      {hint && (
        <p id={`${inputId}-hint`} className="field__hint">
          {hint}
        </p>
      )}
      <input
        {...props}
        id={inputId}
        aria-describedby={description || undefined}
        aria-invalid={error ? true : props["aria-invalid"]}
      />
      {error && (
        <p id={`${inputId}-error`} className="field__error">
          {error}
        </p>
      )}
    </div>
  );
}
