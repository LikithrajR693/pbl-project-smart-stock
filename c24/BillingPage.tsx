import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { ApiError, formatMoney, formatQty, useStoreContext } from "../api/stockApi";
import {
  PAYMENT_METHODS, createInvoice, createKeyTracker, formatDateTime, searchSellable,
  type CreatedInvoice, type InvoiceRequest, type PaymentMethod, type SellableProduct,
} from "../api/tradeApi";
import {
  lineGross, parseMoney, parsePercentHundredths, parseQty, percentOf, preview, qtyToDecimal, toDecimal,
} from "../api/invoiceMath";
import { Modal, useDebounced, useNotice } from "./tradeShared";

interface CartLine { product: SellableProduct; qty: string }
type DiscountMode = "amount" | "percent";

const qtyText = (milli: number) => String(milli / 1000);

function lineError(l: CartLine): string | null {
  const m = parseQty(l.qty);
  if (m === null) return "Enter a quantity above 0 with up to 3 decimals.";
  if (l.product.available !== null && m / 1000 > l.product.available) {
    return `Only ${formatQty(l.product.available)} ${l.product.unit} in stock.`;
  }
  if (lineGross(m, Math.round(l.product.sellingPrice * 100)) === null) return "Amount is too large.";
  return null;
}

export default function BillingPage() {
  const { storeId, currency = "INR" } = useStoreContext();
  const money = useCallback((n: number | null) => formatMoney(n, currency), [currency]);

  // ---- product search
  const [search, setSearch] = useState("");
  const debounced = useDebounced(search, 300);
  const [found, setFound] = useState<{ status: "loading" | "ready" | "error"; items: SellableProduct[]; error: string | null }>(
    { status: "loading", items: [], error: null });
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => {
    if (storeId === null) return;
    const ac = new AbortController();
    setFound((f) => ({ ...f, status: "loading", error: null }));
    searchSellable(storeId, debounced, ac.signal)
      .then((items) => setFound({ status: "ready", items, error: null }))
      .catch((e) => { if (!ac.signal.aborted) setFound((f) => ({ ...f, status: "error", error: (e as Error).message })); });
    return () => ac.abort();
  }, [storeId, debounced, reloadKey]);

  // ---- cart and bill details
  const [cart, setCart] = useState<CartLine[]>([]);
  const [discountMode, setDiscountMode] = useState<DiscountMode>("amount");
  const [discountText, setDiscountText] = useState("");
  const [paymentMethod, setPaymentMethod] = useState<PaymentMethod>("CASH");
  const [customerName, setCustomerName] = useState("");
  const [customerPhone, setCustomerPhone] = useState("");
  const [notice, setNotice] = useNotice();

  const addToCart = (p: SellableProduct) => {
    setCart((c) => {
      const i = c.findIndex((l) => l.product.id === p.id);
      if (i === -1) return [...c, { product: p, qty: "1" }];
      const next = [...c];
      const cur = parseQty(next[i].qty);
      next[i] = { product: p, qty: cur === null ? "1" : qtyText(cur + 1000) }; // refresh price/stock, add one more
      return next;
    });
  };
  const setQty = (id: number, qty: string) => setCart((c) => c.map((l) => (l.product.id === id ? { ...l, qty } : l)));
  const removeLine = (id: number) => setCart((c) => c.filter((l) => l.product.id !== id));

  const lineErrors = useMemo(() => new Map(cart.map((l) => [l.product.id, lineError(l)] as const)), [cart]);
  const prev = useMemo(
    () => preview(cart.map((l) => ({ qtyMilli: parseQty(l.qty), pricePaise: Math.round(l.product.sellingPrice * 100) })), 0),
    [cart],
  );

  const discount = useMemo(() => {
    const t = discountText.trim();
    if (!t) return { paise: 0, error: null as string | null };
    let paise: number | null;
    if (discountMode === "amount") {
      paise = parseMoney(t);
      if (paise === null) return { paise: 0, error: "Enter an amount of 0 or more with up to 2 decimals." };
    } else {
      const h = parsePercentHundredths(t);
      if (h === null) return { paise: 0, error: "Enter a percentage from 0 to 100 with up to 2 decimals." };
      paise = percentOf(prev.subtotal, h);
    }
    if (paise > prev.subtotal) return { paise, error: "Discount is larger than the bill amount." };
    return { paise, error: null };
  }, [discountText, discountMode, prev.subtotal]);

  const totals = useMemo(
    () => preview(cart.map((l) => ({ qtyMilli: parseQty(l.qty), pricePaise: Math.round(l.product.sellingPrice * 100) })), discount.paise),
    [cart, discount.paise],
  );

  const nameError = customerName.length > 120 ? "Name must be 120 characters or fewer." : null;
  const phoneError = customerPhone && !/^[0-9+\-() ]{1,20}$/.test(customerPhone) ? "Use digits, spaces, + - ( ) only, up to 20 characters." : null;
  const hasLineErrors = Array.from(lineErrors.values()).some(Boolean);
  const canCheckout = cart.length > 0 && !hasLineErrors && !discount.error && !nameError && !phoneError && !totals.tooLarge;

  // ---- checkout dialog
  const [checkout, setCheckout] = useState<"closed" | "review" | "done">("closed");
  const [submitting, setSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [created, setCreated] = useState<CreatedInvoice | null>(null);
  const keys = useRef(createKeyTracker());

  const buildRequest = (): InvoiceRequest => {
    const req: InvoiceRequest = {
      paymentMethod,
      items: cart.map((l) => ({ productId: l.product.id, quantity: qtyToDecimal(parseQty(l.qty) as number) })),
    };
    if (discount.paise > 0) req.discountAmount = toDecimal(discount.paise);
    if (customerName.trim()) req.customerName = customerName.trim();
    if (customerPhone.trim()) req.customerPhone = customerPhone.trim();
    return req;
  };

  const confirm = async () => {
    if (submitting || storeId === null || !canCheckout) return;
    setSubmitting(true);
    setSubmitError(null);
    try {
      const body = buildRequest();
      const result = await createInvoice(storeId, body, keys.current.keyFor(body));
      setCreated(result);
      setCheckout("done");
      keys.current.reset();
    } catch (e) {
      const ae = e as ApiError;
      const unsure = ae.status === 0 || ae.status >= 500;
      setSubmitError(ae.message + (unsure
        ? " If you are not sure whether the bill was created, press Confirm again: the same request will not create a second invoice."
        : ""));
    } finally {
      setSubmitting(false);
    }
  };

  const finishBill = () => {
    const number = created?.invoice.invoiceNumber;
    setCheckout("closed");
    setCreated(null);
    setCart([]);
    setDiscountText("");
    setCustomerName("");
    setCustomerPhone("");
    setPaymentMethod("CASH");
    setReloadKey((k) => k + 1); // stock changed
    if (number) setNotice(`Invoice ${number} created. Ready for the next bill.`);
  };

  if (storeId === null) {
    return <div className="ss-state" role="status"><strong>No store selected.</strong> Sign in and choose a store to start billing.</div>;
  }

  const inCart = new Set(cart.map((l) => l.product.id));

  return (
    <div className="ss-page">
      <div className="ss-page__head">
        <div>
          <h2 className="ss-page__title">Billing</h2>
          <p className="ss-page__sub">Search products, build the bill, then confirm to create the invoice.</p>
        </div>
      </div>
      {notice && <div className="ss-banner ss-banner--ok" role="status">{notice}</div>}

      <div className="ss-bill">
        {/* ------------------------------------------------ product search */}
        <section className="ss-card ss-bill__panel" aria-labelledby="bill-search-h">
          <h3 id="bill-search-h">Products</h3>
          <div className="ss-field">
            <label htmlFor="bill-search" className="ss-sr">Search products by name or SKU</label>
            <input id="bill-search" type="search" className="ss-input" placeholder="Search by name or SKU"
              value={search} onChange={(e) => setSearch(e.target.value)} autoComplete="off" data-autofocus />
          </div>

          {found.status === "error" && (
            <div className="ss-banner ss-banner--error" role="alert">
              <span>{found.error}</span>
              <button type="button" className="ss-btn" onClick={() => setReloadKey((k) => k + 1)}>Try again</button>
            </div>
          )}
          {found.status === "loading" && found.items.length === 0 && <div className="ss-state" role="status">Loading products…</div>}
          {found.status === "ready" && found.items.length === 0 && (
            <div className="ss-state"><strong>{debounced.trim() ? "No products match your search." : "No active products yet."}</strong></div>
          )}

          {found.items.length > 0 && (
            <ul className="ss-results" aria-busy={found.status === "loading"} aria-label="Search results">
              {found.items.map((p) => {
                const out = p.available !== null && p.available <= 0;
                return (
                  <li key={p.id} className="ss-result">
                    <div className="ss-result__main">
                      <div className="ss-cell-title">{p.name}</div>
                      <div className="ss-cell-sub">
                        {p.sku} · {p.available === null ? "stock unknown" : `${formatQty(p.available)} ${p.unit} in stock`}
                      </div>
                    </div>
                    <div className="ss-result__meta">
                      <strong>{money(p.sellingPrice)}</strong>
                      <button type="button" className="ss-btn ss-btn--small ss-btn--primary" disabled={out}
                        onClick={() => addToCart(p)} aria-label={`${out ? "Out of stock" : "Add"} ${p.name}`}>
                        {out ? "Out of stock" : inCart.has(p.id) ? "Add 1 more" : "Add"}
                      </button>
                    </div>
                  </li>
                );
              })}
            </ul>
          )}
        </section>

        {/* ------------------------------------------------------- cart */}
        <section className="ss-card ss-bill__panel ss-bill__cart" aria-labelledby="bill-cart-h">
          <h3 id="bill-cart-h">Cart {cart.length > 0 && <span className="ss-muted">({cart.length} item{cart.length === 1 ? "" : "s"})</span>}</h3>

          {cart.length === 0 ? (
            <div className="ss-cart-empty">The cart is empty. Add products from the list.</div>
          ) : (
            <ul className="ss-cart-lines">
              {cart.map((l) => {
                const err = lineErrors.get(l.product.id);
                const m = parseQty(l.qty);
                const gross = m === null ? null : lineGross(m, Math.round(l.product.sellingPrice * 100));
                const errId = `cl-err-${l.product.id}`;
                return (
                  <li key={l.product.id} className="ss-cart-line">
                    <div>
                      <div className="ss-cell-title">{l.product.name}</div>
                      <div className="ss-cell-sub">{money(l.product.sellingPrice)} per {l.product.unit}</div>
                    </div>
                    <div className="ss-field">
                      <label className="ss-sr" htmlFor={`cl-q-${l.product.id}`}>Quantity of {l.product.name}</label>
                      <input id={`cl-q-${l.product.id}`} className="ss-input" inputMode="decimal" value={l.qty}
                        onChange={(e) => setQty(l.product.id, e.target.value)}
                        aria-invalid={err ? true : undefined} aria-describedby={err ? errId : undefined} />
                    </div>
                    <div className="ss-cart-line__total">{gross === null ? "–" : money(toDecimal(gross))}</div>
                    <button type="button" className="ss-btn ss-btn--ghost ss-btn--small" onClick={() => removeLine(l.product.id)}
                      aria-label={`Remove ${l.product.name}`}>✕</button>
                    {err && <div className="ss-error-text ss-cart-line__err" id={errId} role="alert">{err}</div>}
                  </li>
                );
              })}
            </ul>
          )}

          <div className="ss-discount">
            <div className="ss-field">
              <label htmlFor="bill-dmode">Discount type</label>
              <select id="bill-dmode" className="ss-input" value={discountMode}
                onChange={(e) => setDiscountMode(e.target.value as DiscountMode)}>
                <option value="amount">Amount ({currency})</option>
                <option value="percent">Percent (%)</option>
              </select>
            </div>
            <div className="ss-field">
              <label htmlFor="bill-discount">Discount on the whole bill</label>
              <input id="bill-discount" className="ss-input" inputMode="decimal" placeholder="0" value={discountText}
                onChange={(e) => setDiscountText(e.target.value)} aria-invalid={discount.error ? true : undefined}
                aria-describedby={discount.error ? "bill-discount-err" : undefined} />
              {discount.error && <div className="ss-error-text" id="bill-discount-err" role="alert">{discount.error}</div>}
            </div>
          </div>

          <div className="ss-grid">
            <div className="ss-field">
              <label htmlFor="bill-pay">Payment method</label>
              <select id="bill-pay" className="ss-input" value={paymentMethod} onChange={(e) => setPaymentMethod(e.target.value as PaymentMethod)}>
                {PAYMENT_METHODS.map((p) => <option key={p.value} value={p.value}>{p.label}</option>)}
              </select>
            </div>
            <div className="ss-field">
              <label htmlFor="bill-phone">Customer phone (optional)</label>
              <input id="bill-phone" className="ss-input" inputMode="tel" maxLength={20} value={customerPhone}
                onChange={(e) => setCustomerPhone(e.target.value)} aria-invalid={phoneError ? true : undefined} />
              {phoneError && <div className="ss-error-text" role="alert">{phoneError}</div>}
            </div>
          </div>
          <div className="ss-field">
            <label htmlFor="bill-name">Customer name (optional)</label>
            <input id="bill-name" className="ss-input" maxLength={120} value={customerName}
              onChange={(e) => setCustomerName(e.target.value)} aria-invalid={nameError ? true : undefined} />
            {nameError && <div className="ss-error-text" role="alert">{nameError}</div>}
          </div>
          {paymentMethod === "CREDIT" && (
            <div className="ss-banner ss-banner--warn" role="status">
              Credit bills are recorded as sales, but SmartStock does not track what the customer still owes yet.
            </div>
          )}

          <div className="ss-totals" aria-live="polite">
            <div className="ss-totals__row"><span>Subtotal</span><span>{money(toDecimal(totals.subtotal))}</span></div>
            <div className="ss-totals__row"><span>Discount</span><span>− {money(toDecimal(totals.discount))}</span></div>
            <div className="ss-totals__row ss-totals__row--final"><span>Total before tax</span><span>{money(toDecimal(totals.beforeTax))}</span></div>
            <div className="ss-totals__note">The store's tax is added by the server when the invoice is created; the final total is shown on the confirmation.</div>
          </div>

          <button type="button" className="ss-btn ss-btn--primary" disabled={!canCheckout}
            onClick={() => { setSubmitError(null); setCheckout("review"); }}>
            Review and confirm
          </button>
        </section>
      </div>

      {checkout === "review" && (
        <Modal title="Confirm invoice" onClose={() => setCheckout("closed")} busy={submitting} wide>
          <div className="ss-dialog__scroll">
            {submitError && <div className="ss-banner ss-banner--error" role="alert">{submitError}</div>}
            <p style={{ margin: 0 }}>Creating the invoice deducts this stock immediately. Prices are taken from the product list by the server.</p>
            <div className="ss-card ss-table-wrap">
              <table className="ss-table ss-table--compact">
                <thead><tr><th scope="col">Item</th><th scope="col" className="num">Qty</th><th scope="col" className="num">Price</th><th scope="col" className="num">Amount</th></tr></thead>
                <tbody>
                  {cart.map((l) => {
                    const m = parseQty(l.qty) as number;
                    const g = lineGross(m, Math.round(l.product.sellingPrice * 100)) as number;
                    return (
                      <tr key={l.product.id}>
                        <td><div className="ss-cell-title">{l.product.name}</div><div className="ss-cell-sub">{l.product.sku}</div></td>
                        <td className="num">{formatQty(m / 1000)} {l.product.unit}</td>
                        <td className="num">{money(l.product.sellingPrice)}</td>
                        <td className="num">{money(toDecimal(g))}</td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
            <div className="ss-grid">
              <dl className="ss-kv">
                <dt>Payment</dt><dd>{PAYMENT_METHODS.find((p) => p.value === paymentMethod)?.label}</dd>
                <dt>Customer</dt><dd>{customerName.trim() || "–"}{customerPhone.trim() ? ` · ${customerPhone.trim()}` : ""}</dd>
              </dl>
              <div className="ss-totals">
                <div className="ss-totals__row"><span>Subtotal</span><span>{money(toDecimal(totals.subtotal))}</span></div>
                <div className="ss-totals__row"><span>Discount</span><span>− {money(toDecimal(totals.discount))}</span></div>
                <div className="ss-totals__row ss-totals__row--final"><span>Before tax</span><span>{money(toDecimal(totals.beforeTax))}</span></div>
              </div>
            </div>
          </div>
          <div className="ss-dialog__foot">
            <button type="button" className="ss-btn" onClick={() => setCheckout("closed")} disabled={submitting}>Back to cart</button>
            <button type="button" className="ss-btn ss-btn--primary" onClick={confirm} disabled={submitting}>
              {submitting ? "Creating invoice…" : "Confirm and create invoice"}
            </button>
          </div>
        </Modal>
      )}

      {checkout === "done" && created && (
        <Modal title="Invoice confirmed" onClose={finishBill} wide printable>
          <div className="ss-dialog__scroll">
            {created.duplicate && (
              <div className="ss-banner ss-banner--warn" role="status">
                This bill had already been created. The original invoice is shown and no stock was deducted again.
              </div>
            )}
            <div className="ss-invoice-head">
              <div>
                <h3>{created.invoice.invoiceNumber}</h3>
                <div className="ss-muted">{formatDateTime(created.invoice.invoiceDate)}</div>
              </div>
              <dl className="ss-kv">
                <dt>Status</dt><dd>{created.invoice.status}</dd>
                <dt>Payment</dt><dd>{PAYMENT_METHODS.find((p) => p.value === created.invoice.paymentMethod)?.label ?? "–"}</dd>
                <dt>Customer</dt><dd>{created.invoice.customerName ?? "–"}{created.invoice.customerPhone ? ` · ${created.invoice.customerPhone}` : ""}</dd>
                {created.invoice.createdByName && (<><dt>Billed by</dt><dd>{created.invoice.createdByName}</dd></>)}
              </dl>
            </div>
            <div className="ss-card ss-table-wrap">
              <table className="ss-table ss-table--compact">
                <thead><tr><th scope="col">Item</th><th scope="col" className="num">Qty</th><th scope="col" className="num">Price</th><th scope="col" className="num">Discount</th><th scope="col" className="num">Total</th></tr></thead>
                <tbody>
                  {created.invoice.items.map((i) => (
                    <tr key={i.id}>
                      <td><div className="ss-cell-title">{i.productName}</div><div className="ss-cell-sub">{i.sku}</div></td>
                      <td className="num">{formatQty(i.quantity)}</td>
                      <td className="num">{money(i.unitPrice)}</td>
                      <td className="num">{money(i.discountAmount)}</td>
                      <td className="num">{money(i.lineTotal)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <div className="ss-totals">
              <div className="ss-totals__row"><span>Subtotal</span><span>{money(created.invoice.subtotalAmount)}</span></div>
              <div className="ss-totals__row"><span>Discount</span><span>− {money(created.invoice.discountAmount)}</span></div>
              <div className="ss-totals__row"><span>Tax</span><span>{money(created.invoice.taxAmount)}</span></div>
              <div className="ss-totals__row ss-totals__row--final"><span>Final total</span><span>{money(created.invoice.totalAmount)}</span></div>
            </div>
          </div>
          <div className="ss-dialog__foot ss-no-print">
            <button type="button" className="ss-btn" onClick={() => window.print()}>Print</button>
            <button type="button" className="ss-btn ss-btn--primary" onClick={finishBill} data-autofocus>New bill</button>
          </div>
        </Modal>
      )}
    </div>
  );
}
