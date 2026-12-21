import { useRef, useState } from "react";
import { Link } from "react-router";
import type { Variant } from "../catalog/contracts";
import { PriceLabel } from "../../shared/ui/PriceLabel";
import { formatVnd } from "../../shared/lib/vnd";
import { configurationErrors, stripJava } from "./configuration";
import { useCart } from "./cartContext";
import { PixelIcon } from "../../shared/ui/PixelIcon";
import { CartFeedback } from "./CartFeedback";

export function ProductConfigurator({ variant, showBasePrice = true }: { variant: Variant; showBasePrice?: boolean }) {
  const { state, coordinator } = useCart();
  const [values, setValues] = useState<Record<string, string>>({});
  const [texts, setTexts] = useState<Record<string, string>>({});
  const [quantity, setQuantity] = useState("1");
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [added, setAdded] = useState(false);
  const feedback = useRef<HTMLDivElement>(null);
  const names = new Map(
    variant.groups.flatMap((g) => g.values).map((v) => [v.id, v.name]),
  );
  const disabled = state.busy || state.uncertain || !state.cart;
  const config = {
    quantity: Number(quantity),
    choices: Object.entries(values)
      .filter(([, q]) => q !== "0" && q !== "")
      .map(([valueId, q]) => ({ valueId, quantity: Number(q) })),
    texts: Object.entries(texts)
      .filter(([, t]) => stripJava(t) !== "")
      .map(([groupId, text]) => ({ groupId, text })),
  };
  const validation = configurationErrors(variant, config);
  let estimate: string | undefined;
  if (!Object.keys(validation).length && config.choices.length <= 100 && config.texts.length <= 10) {
    let unitPrice = BigInt(variant.priceVnd);
    for (const group of variant.groups) {
      if (config.texts.some((text) => text.groupId === group.id)) {
        unitPrice += BigInt(group.textSurchargeVnd);
      }
      for (const option of group.values) {
        const choice = config.choices.find(({ valueId }) => valueId === option.id);
        if (choice) unitPrice += BigInt(option.surchargeVnd) * BigInt(choice.quantity);
      }
    }
    const total = unitPrice * BigInt(config.quantity);
    if (total <= 9223372036854775807n) estimate = formatVnd(total.toString());
  }

  function updateQuantity(next: string) {
    setQuantity(next);
    setAdded(false);
  }

  return (
    <form
      className="variant-options configurator"
      aria-label="Tùy chỉnh sản phẩm"
      onSubmit={(event) => {
        event.preventDefault();
        const invalid = { ...validation };
        if (
          state.cart &&
          state.cart.lines.reduce((sum, line) => sum + line.quantity, 0) +
            config.quantity >
            50
        )
          invalid.quantity =
            "Giỏ chỉ nhận tối đa 50 sản phẩm. Hãy giảm số lượng hoặc chỉnh lại giỏ.";
        setErrors(invalid);
        setAdded(false);
        if (Object.keys(invalid).length) {
          feedback.current?.focus();
          return;
        }
        if (disabled || !state.cart) return;
        void coordinator
          .mutate({
            path: "/cart/items",
            method: "POST",
            body: {
              ...config,
              variantId: variant.id,
              expectedVersion: state.cart.version,
            },
          })
          .then(setAdded);
      }}
    >
      {showBasePrice && <PriceLabel basePriceVnd={variant.priceVnd} />}
      {variant.groups.length === 0 && (
        <p className="option-note">Món này không cần chọn thêm tùy chọn.</p>
      )}
      <div
        ref={feedback}
        tabIndex={-1}
        role={Object.keys(errors).length ? "alert" : undefined}
      >
        {Object.entries(errors).map(([id, message]) => (
          <p key={id} id={`error-${id}`} className="field-error">
            {message}
          </p>
        ))}
      </div>
      {variant.groups.map((group) => (
        <fieldset
          className="option-group"
          key={group.id}
          aria-describedby={`hint-${group.id}${errors[group.id] ? ` error-${group.id}` : ""}`}
        >
          <legend>
            <span className="option-group-heading">
              <span>{group.name}</span>
              <small className={group.minSelections ? "option-required" : undefined}>
                {group.minSelections ? "Bắt buộc" : "Không bắt buộc"}
              </small>
            </span>
          </legend>
          <p className="option-note" id={`hint-${group.id}`}>
            {group.mode === "TEXT"
              ? `Tối đa ${group.maxTextLength} ký tự. Phụ phí nội dung: ${formatVnd(group.textSurchargeVnd)}.`
              : `Từ ${group.minSelections} đến ${group.maxSelections} đơn vị lựa chọn.`}
          </p>
          {group.mode === "TEXT" ? (
            <label>
              Nội dung {group.name}
              <input
                disabled={state.busy || state.uncertain}
                type="text"
                autoComplete="off"
                value={texts[group.id] ?? ""}
                aria-invalid={!!errors[group.id]}
                onChange={(e) => {
                  setTexts({ ...texts, [group.id]: e.target.value });
                  setAdded(false);
                }}
              />
            </label>
          ) : (
            <>
              {group.mode === "SINGLE_CHOICE" && group.minSelections === 0 && (
                <label className="option-control">
                  <input
                    disabled={state.busy || state.uncertain}
                    type="radio"
                    name={group.id}
                    checked={!group.values.some((v) => values[v.id] === "1")}
                    onChange={() => {
                      setValues((old) => ({
                        ...old,
                        ...Object.fromEntries(
                          group.values.map((v) => [v.id, "0"]),
                        ),
                      }));
                      setAdded(false);
                    }}
                  />
                  Không chọn
                </label>
              )}
              {group.values.map((value) => (
                <label className="option-control" key={value.id}>
                  {group.mode === "SINGLE_CHOICE" && (
                    <input
                      disabled={state.busy || state.uncertain}
                      type="radio"
                      name={group.id}
                      checked={values[value.id] === "1"}
                      onChange={() => {
                        setValues((old) => ({
                          ...old,
                          ...Object.fromEntries(
                            group.values.map((v) => [
                              v.id,
                              v.id === value.id ? "1" : "0",
                            ]),
                          ),
                        }));
                        setAdded(false);
                      }}
                    />
                  )}
                  <span>
                    {value.name}
                    <small>
                      Tối đa {value.maxQuantity} đơn vị · +{" "}
                      {formatVnd(value.surchargeVnd)} / đơn vị lựa chọn
                    </small>
                  </span>
                  {group.mode === "MULTI_CHOICE" && (
                    <input
                      disabled={state.busy || state.uncertain}
                      type="number"
                      aria-label={`Số lượng ${value.name}`}
                      min={0}
                      max={value.maxQuantity}
                      step={1}
                      value={values[value.id] ?? "0"}
                      onChange={(e) => {
                        setValues({ ...values, [value.id]: e.target.value });
                        setAdded(false);
                      }}
                    />
                  )}
                </label>
              ))}
            </>
          )}
        </fieldset>
      ))}
      {variant.exclusions.length > 0 && (
        <section className="option-exclusions">
          <h2>Không kết hợp cùng nhau</h2>
          <ul>
            {variant.exclusions.map((p) => (
              <li key={`${p.firstValueId}-${p.secondValueId}`}>
                {names.get(p.firstValueId)} và {names.get(p.secondValueId)}
              </li>
            ))}
          </ul>
        </section>
      )}
      <div className="cart-purchase-actions">
        <div className="cart-quantity-control">
          <label htmlFor="product-quantity">Số lượng sản phẩm</label>
          <div className="cart-quantity-stepper">
            <button type="button" aria-label="Giảm số lượng" disabled={state.busy || state.uncertain || Number(quantity) <= 1} onClick={() => updateQuantity(String(Math.max(1, (Number(quantity) || 1) - 1)))}>−</button>
            <input
              id="product-quantity"
              disabled={state.busy || state.uncertain}
              type="number"
              min={1}
              max={10}
              step={1}
              value={quantity}
              onChange={(event) => updateQuantity(event.target.value)}
            />
            <button type="button" aria-label="Tăng số lượng" disabled={state.busy || state.uncertain || Number(quantity) >= 10} onClick={() => updateQuantity(String(Math.min(10, (Number(quantity) || 0) + 1)))}>+</button>
          </div>
        </div>
        <button className="button button--primary" disabled={disabled} type="submit" aria-describedby="product-estimate-note">
          <PixelIcon name="cart" />
          {state.busy ? "Đang xác nhận…" : "Thêm vào giỏ"}
          {!state.busy && estimate && <span aria-hidden="true"> · {estimate}</span>}
        </button>
      </div>
      <p className="option-note" id="product-estimate-note">
        {estimate && <>Dự kiến {estimate}. </>}Giá cuối cùng được xác nhận khi thêm vào giỏ.
      </p>
      {added && (
        <p role="status">
          Đã thêm vào giỏ. <Link to="/cart">Xem giỏ hàng</Link>
        </p>
      )}
      {!state.cart && !state.error && (
        <p role="status">Đang kiểm tra giỏ hiện tại…</p>
      )}
      <CartFeedback />
    </form>
  );
}
