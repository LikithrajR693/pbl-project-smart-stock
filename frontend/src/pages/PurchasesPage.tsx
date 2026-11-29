import { useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from "react";
import { ApiError, formatMoney, formatQty, useStoreContext } from "../api/stockApi";
import {
  PO_STATUS_LABEL, createKeyTracker, createPurchaseOrder, formatDate, formatDateTime, getPurchaseOrder,
  listPurchaseOrders, listSuppliers, receiveGoods, searchCatalog,
  type CatalogProduct, type Paged, type PurchaseOrder, type PurchaseOrderStatus, type PurchaseOrderSummary, type Supplier,
} from "../api/tradeApi";
import { lineGross, parseMoney, parseQty, qtyToDecimal, toDecimal } from "../api/invoiceMath";
import { Modal, useDebounced, useNotice } from "./tradeShared";

const PAGE_SIZE = 20;
const STATUSES: PurchaseOrderStatus[] = ["DRAFT", "ORDERED", "PARTIALLY_RECEIVED", "RECEIVED", "CANCELLED"];

function statusBadge(s: PurchaseOrderStatus) {
  const cls = s === "RECEIVED" ? "ok" : s === "CANCELLED" ? "out" : s === "DRAFT" ? "neutral" : "info";
  return <span className={`ss-badge ss-badge--${cls}`}>{PO_STATUS_LABEL[s] ?? s}</span>;
}

const toDecimalOrUndef = (s: string): number | undefined => {
  const p = parseMoney(s);
  return p === null || !s.trim() ? undefined : toDecimal(p);
};

// ------------------------------------------------------------ product picker
function ProductPicker({ storeId, onPick, disabled }: { storeId: number; onPick: (p: CatalogProduct) => void; disabled?: boolean }) {
  const [q, setQ] = useState("");
  const dq = useDebounced(q, 300);
  const [open, setOpen] = useState(false);
  const [state, setState] = useState<{ loading: boolean; items: CatalogProduct[]; error: string | null }>({ loading: false, items: [], error: null });

  useEffect(() => {
    if (!open) return;
    const ac = new AbortController();
    setState((s) => ({ ...s, loading: true, error: null }));
    searchCatalog(storeId, dq, ac.signal)
      .then((items) => setState({ loading: false, items, error: null }))
      .catch((e) => { if (!ac.signal.aborted) setState({ loading: false, items: [], error: (e as Error).message }); });
    return () => ac.abort();
  }, [storeId, dq, open]);

  return (
    <div className="ss-picker"
      onBlur={(e) => { if (!e.currentTarget.contains(e.relatedTarget as Node | null)) setOpen(false); }}>
      <label htmlFor="po-product-search" className="ss-sr">Search products to add</label>
      <input id="po-product-search" type="search" className="ss-input" placeholder="Search a product by name or SKU to add it"
        value={q} disabled={disabled} autoComplete="off" role="combobox" aria-expanded={open} aria-controls="po-product-list"
        onFocus={() => setOpen(true)}
        onChange={(e) => { setQ(e.target.value); setOpen(true); }}
        onKeyDown={(e) => { if (e.key === "Escape" && open) { e.stopPropagation(); setOpen(false); } }} />
      {open && (
        <ul className="ss-picker__list" id="po-product-list">
          {state.loading && <li className="ss-picker__empty">Searching…</li>}
          {state.error && <li className="ss-picker__empty" role="alert">{state.error}</li>}
          {!state.loading && !state.error && state.items.length === 0 && <li className="ss-picker__empty">No products found.</li>}
          {state.items.map((p) => (
            <li key={p.id}>
              <button type="button" className="ss-picker__option"
                onClick={() => { onPick(p); setQ(""); setOpen(false); }}>
                <span><span className="ss-cell-title">{p.name}</span> <span className="ss-cell-sub">{p.sku}</span></span>
                <span className="ss-muted">{p.purchasePrice === null ? "" : `cost ${p.purchasePrice}`}</span>
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

// -------------------------------------------------------- new purchase order
interface PoLine { product: CatalogProduct; qty: string; price: string }

function NewOrderDialog({ storeId, suppliers, currency, onClose, onCreated }: {
  storeId: number; suppliers: Supplier[]; currency: string; onClose: () => void;
  onCreated: (message: string) => void;
}) {
  const [supplierId, setSupplierId] = useState("");
  const [orderDate, setOrderDate] = useState("");
  const [expected, setExpected] = useState("");
  const [tax, setTax] = useState("");
  const [notes, setNotes] = useState("");
  const [draft, setDraft] = useState(false);
  const [lines, setLines] = useState<PoLine[]>([]);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [serverError, setServerError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [dupNote, setDupNote] = useState<string | null>(null);
  const keys = useRef(createKeyTracker());
  const money = (n: number) => formatMoney(n, currency);

  const addProduct = (p: CatalogProduct) => {
    setDupNote(null);
    setLines((ls) => {
      if (ls.some((l) => l.product.id === p.id)) { setDupNote(`${p.name} is already on this order. Change its quantity instead.`); return ls; }
      return [...ls, { product: p, qty: "", price: "" }];
    });
  };
  const patch = (id: number, k: "qty" | "price", v: string) =>
    setLines((ls) => ls.map((l) => (l.product.id === id ? { ...l, [k]: v } : l)));

  const estimate = useMemo(() => {
    let sum = 0, unpriced = 0;
    for (const l of lines) {
      const q = parseQty(l.qty), pr = l.price.trim() ? parseMoney(l.price) : null;
      if (q === null) continue;
      if (pr === null) { unpriced++; continue; }
      sum += lineGross(q, pr) ?? 0;
    }
    return { sum, unpriced };
  }, [lines]);

  const validate = () => {
    const e: Record<string, string> = {};
    if (!supplierId) e.supplier = "Choose a supplier.";
    if (lines.length === 0) e.items = "Add at least one product.";
    lines.forEach((l) => {
      if (parseQty(l.qty) === null) e[`q${l.product.id}`] = "Enter a quantity above 0 (up to 3 decimals).";
      if (l.price.trim() && parseMoney(l.price) === null) e[`p${l.product.id}`] = "Enter a price of 0 or more (up to 2 decimals).";
    });
    if (tax.trim() && parseMoney(tax) === null) e.tax = "Enter tax of 0 or more (up to 2 decimals).";
    if (orderDate && expected && expected < orderDate) e.expected = "Expected delivery cannot be before the order date.";
    if (notes.length > 500) e.notes = "Notes must be 500 characters or fewer.";
    return e;
  };

  const submit = async (ev: FormEvent) => {
    ev.preventDefault();
    if (saving) return;
    const errs = validate();
    setErrors(errs);
    setServerError(null);
    if (Object.keys(errs).length) return;
    const body = {
      supplierId: Number(supplierId),
      ...(orderDate ? { orderDate } : {}),
      ...(expected ? { expectedDeliveryDate: expected } : {}),
      ...(tax.trim() ? { taxAmount: toDecimalOrUndef(tax) } : {}),
      ...(notes.trim() ? { notes: notes.trim() } : {}),
      placeOrder: !draft,
      items: lines.map((l) => ({
        productId: l.product.id,
        quantity: qtyToDecimal(parseQty(l.qty) as number),
        ...(l.price.trim() ? { unitPrice: toDecimalOrUndef(l.price) } : {}),
      })),
    };
    setSaving(true);
    try {
      const { order, duplicate } = await createPurchaseOrder(storeId, body, keys.current.keyFor(body));
      keys.current.reset();
      onCreated(duplicate
        ? `This order had already been created: ${order.poNumber} is shown and nothing new was added.`
        : `Purchase order ${order.poNumber} ${draft ? "saved as a draft" : "sent"}. Stock only changes when goods are received.`);
    } catch (err) {
      const ae = err as ApiError;
      setServerError(ae.message + (ae.status === 0 || ae.status >= 500
        ? " If you are not sure whether the order was created, press Create again: the same request will not create a second order." : ""));
      setSaving(false);
    }
  };

  const err = (k: string) => errors[k] && <div className="ss-error-text" role="alert">{errors[k]}</div>;

  return (
    <Modal title="New purchase order" onClose={onClose} busy={saving} wide>
      <form onSubmit={submit} noValidate style={{ display: "flex", flexDirection: "column", minHeight: 0, flex: 1 }}>
        <div className="ss-dialog__scroll">
          {serverError && <div className="ss-banner ss-banner--error" role="alert">{serverError}</div>}
          <div className="ss-grid">
            <div className="ss-field">
              <label htmlFor="po-supplier">Supplier *</label>
              <select id="po-supplier" className="ss-input" value={supplierId} disabled={saving} data-autofocus
                onChange={(e) => setSupplierId(e.target.value)} aria-invalid={errors.supplier ? true : undefined}>
                <option value="">Choose a supplier</option>
                {suppliers.filter((s) => s.active).map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
              </select>
              {err("supplier")}
            </div>
            <div className="ss-field">
              <label htmlFor="po-tax">Tax on supplier's bill ({currency})</label>
              <input id="po-tax" className="ss-input" inputMode="decimal" placeholder="0" value={tax} disabled={saving}
                onChange={(e) => setTax(e.target.value)} aria-invalid={errors.tax ? true : undefined} />
              {err("tax")}
            </div>
            <div className="ss-field">
              <label htmlFor="po-date">Order date</label>
              <input id="po-date" type="date" className="ss-input" value={orderDate} disabled={saving} onChange={(e) => setOrderDate(e.target.value)} />
              <div className="ss-hint">Leave empty for today.</div>
            </div>
            <div className="ss-field">
              <label htmlFor="po-expected">Expected delivery</label>
              <input id="po-expected" type="date" className="ss-input" value={expected} disabled={saving}
                onChange={(e) => setExpected(e.target.value)} aria-invalid={errors.expected ? true : undefined} />
              {errors.expected ? err("expected") : <div className="ss-hint">Leave empty to use the supplier's usual delivery time.</div>}
            </div>
          </div>

          <div className="ss-field">
            <span style={{ fontSize: 13, fontWeight: 600 }}>Products *</span>
            <ProductPicker storeId={storeId} onPick={addProduct} disabled={saving} />
            {err("items")}
            {dupNote && <div className="ss-hint" role="status">{dupNote}</div>}
          </div>

          {lines.length > 0 && (
            <ul className="ss-po-items">
              {lines.map((l) => (
                <li key={l.product.id}>
                  <div className="ss-po-item">
                    <div>
                      <div className="ss-cell-title">{l.product.name}</div>
                      <div className="ss-cell-sub">{l.product.sku} · {l.product.unit}</div>
                    </div>
                    <div className="ss-field">
                      <label className="ss-sr" htmlFor={`po-q-${l.product.id}`}>Quantity of {l.product.name}</label>
                      <input id={`po-q-${l.product.id}`} className="ss-input" inputMode="decimal" placeholder="Quantity" value={l.qty} disabled={saving}
                        onChange={(e) => patch(l.product.id, "qty", e.target.value)} aria-invalid={errors[`q${l.product.id}`] ? true : undefined} />
                    </div>
                    <div className="ss-field">
                      <label className="ss-sr" htmlFor={`po-p-${l.product.id}`}>Unit price of {l.product.name}</label>
                      <input id={`po-p-${l.product.id}`} className="ss-input" inputMode="decimal" placeholder="Supplier price" value={l.price} disabled={saving}
                        onChange={(e) => patch(l.product.id, "price", e.target.value)} aria-invalid={errors[`p${l.product.id}`] ? true : undefined} />
                    </div>
                    <button type="button" className="ss-btn ss-btn--ghost ss-btn--small" disabled={saving} aria-label={`Remove ${l.product.name}`}
                      onClick={() => setLines((ls) => ls.filter((x) => x.product.id !== l.product.id))}>✕</button>
                  </div>
                  {err(`q${l.product.id}`)}{err(`p${l.product.id}`)}
                </li>
              ))}
            </ul>
          )}
          {lines.length > 0 && (
            <div className="ss-hint">
              Leave the price empty to use the supplier's current price.
              {estimate.sum > 0 && ` Priced lines so far: ${money(toDecimal(estimate.sum))}`}
              {estimate.unpriced > 0 && ` (${estimate.unpriced} line${estimate.unpriced === 1 ? "" : "s"} will use the supplier price).`}
            </div>
          )}

          <div className="ss-field">
            <label htmlFor="po-notes">Notes</label>
            <textarea id="po-notes" className="ss-input ss-textarea" maxLength={500} value={notes} disabled={saving}
              onChange={(e) => setNotes(e.target.value)} />
            {err("notes")}
          </div>
          <label className="ss-check">
            <input type="checkbox" checked={draft} disabled={saving} onChange={(e) => setDraft(e.target.checked)} />
            Save as a draft instead of sending to the supplier
          </label>
        </div>
        <div className="ss-dialog__foot">
          <button type="button" className="ss-btn" onClick={onClose} disabled={saving}>Cancel</button>
          <button type="submit" className="ss-btn ss-btn--primary" disabled={saving}>
            {saving ? "Saving…" : draft ? "Save draft" : "Create purchase order"}
          </button>
        </div>
      </form>
    </Modal>
  );
}

// ------------------------------------------------ order detail + goods receipt
interface RecvLine { qty: string; cost: string; batch: string; mfg: string; exp: string }
const EMPTY_RECV: RecvLine = { qty: "", cost: "", batch: "", mfg: "", exp: "" };

function OrderDialog({ storeId, orderId, currency, canReceive, onClose, onChanged }: {
  storeId: number; orderId: number; currency: string; canReceive: boolean; onClose: () => void; onChanged: () => void;
}) {
  const [order, setOrder] = useState<PurchaseOrder | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [mode, setMode] = useState<"view" | "receive">("view");
  const [recv, setRecv] = useState<Record<number, RecvLine>>({});
  const [invoiceNo, setInvoiceNo] = useState("");
  const [notes, setNotes] = useState("");
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [serverError, setServerError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [banner, setBanner] = useState<string | null>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const keys = useRef(createKeyTracker());
  const money = (n: number) => formatMoney(n, currency);

  useEffect(() => {
    const ac = new AbortController();
    getPurchaseOrder(storeId, orderId, ac.signal)
      .then((o) => { setOrder(o); setLoadError(null); })
      .catch((e) => { if (!ac.signal.aborted) setLoadError((e as Error).message); });
    return () => ac.abort();
  }, [storeId, orderId, reloadKey]);

  const receivable = order !== null && (order.status === "ORDERED" || order.status === "PARTIALLY_RECEIVED");
  const open = order?.items.filter((i) => i.quantityRemaining > 0) ?? [];
  const line = (id: number): RecvLine => recv[id] ?? EMPTY_RECV;
  const patch = (id: number, k: keyof RecvLine, v: string) => setRecv((r) => ({ ...r, [id]: { ...line(id), [k]: v } }));

  const startReceive = () => { setRecv({}); setInvoiceNo(""); setNotes(""); setErrors({}); setServerError(null); setBanner(null); keys.current.reset(); setMode("receive"); };

  const submit = async (ev: FormEvent) => {
    ev.preventDefault();
    if (saving || !order) return;
    const e: Record<string, string> = {};
    const items: { purchaseOrderItemId: number; quantity: number; unitCost?: number; batchCode?: string; manufacturedDate?: string; expiryDate?: string }[] = [];
    for (const it of open) {
      const l = line(it.id);
      if (!l.qty.trim()) continue; // not delivered in this receipt
      const q = parseQty(l.qty);
      if (q === null) { e[`q${it.id}`] = "Enter a quantity above 0 (up to 3 decimals)."; continue; }
      if (q > Math.round(it.quantityRemaining * 1000)) {
        e[`q${it.id}`] = `Only ${formatQty(it.quantityRemaining)} still to receive. Receiving more than ordered is not allowed.`;
        continue;
      }
      if (l.cost.trim() && parseMoney(l.cost) === null) e[`c${it.id}`] = "Enter a cost of 0 or more (up to 2 decimals).";
      if (l.batch.length > 64) e[`b${it.id}`] = "Batch code must be 64 characters or fewer.";
      if (l.mfg && l.exp && l.exp < l.mfg) e[`d${it.id}`] = "Expiry cannot be before the manufacturing date.";
      items.push({
        purchaseOrderItemId: it.id,
        quantity: qtyToDecimal(q),
        ...(l.cost.trim() ? { unitCost: toDecimalOrUndef(l.cost) } : {}),
        ...(l.batch.trim() ? { batchCode: l.batch.trim() } : {}),
        ...(l.mfg ? { manufacturedDate: l.mfg } : {}),
        ...(l.exp ? { expiryDate: l.exp } : {}),
      });
    }
    if (items.length === 0 && Object.keys(e).length === 0) e.form = "Enter the quantity received for at least one product.";
    if (invoiceNo.length > 60) e.invoiceNo = "Supplier invoice number must be 60 characters or fewer.";
    if (notes.length > 500) e.notes = "Notes must be 500 characters or fewer.";
    setErrors(e);
    setServerError(null);
    if (Object.keys(e).length) return;

    const body = {
      ...(invoiceNo.trim() ? { supplierInvoiceNumber: invoiceNo.trim() } : {}),
      ...(notes.trim() ? { notes: notes.trim() } : {}),
      items,
    };
    setSaving(true);
    try {
      const res = await receiveGoods(storeId, orderId, body, keys.current.keyFor(body));
      keys.current.reset();
      setBanner(res.duplicate
        ? `This delivery had already been recorded (${res.receipt.receiptNumber}); no stock was added again.`
        : `Goods received (${res.receipt.receiptNumber}). Stock was increased. Order is now ${PO_STATUS_LABEL[res.orderStatus] ?? res.orderStatus}.`);
      setMode("view");
      setReloadKey((k) => k + 1);
      onChanged();
    } catch (err) {
      const ae = err as ApiError;
      setServerError(ae.message + (ae.status === 0 || ae.status >= 500
        ? " If you are not sure whether the delivery was recorded, press Save again: the same request will not add the stock twice." : ""));
    } finally {
      setSaving(false);
    }
  };

  const err = (k: string) => errors[k] && <div className="ss-error-text" role="alert">{errors[k]}</div>;

  return (
    <Modal title={order ? `Purchase order ${order.poNumber}` : "Purchase order"} onClose={onClose} busy={saving} wide>
      {!order && !loadError && <div className="ss-state" role="status">Loading purchase order…</div>}
      {loadError && (
        <div className="ss-dialog__scroll">
          <div className="ss-banner ss-banner--error" role="alert">
            <span>{loadError}</span>
            <button type="button" className="ss-btn" onClick={() => setReloadKey((k) => k + 1)}>Try again</button>
          </div>
        </div>
      )}

      {order && mode === "view" && (
        <>
          <div className="ss-dialog__scroll">
            {banner && <div className="ss-banner ss-banner--ok" role="status">{banner}</div>}
            <div className="ss-invoice-head">
              <div>
                <h3 style={{ margin: 0, fontSize: 18 }}>{order.supplierName}</h3>
                <div style={{ marginTop: 6 }}>{statusBadge(order.status)}</div>
              </div>
              <dl className="ss-kv">
                <dt>Ordered</dt><dd>{formatDate(order.orderDate)}</dd>
                <dt>Expected</dt><dd>{formatDate(order.expectedDeliveryDate)}</dd>
                {order.createdByName && (<><dt>Created by</dt><dd>{order.createdByName}</dd></>)}
              </dl>
            </div>
            {order.notes && <p style={{ margin: 0 }}>{order.notes}</p>}

            <div className="ss-card ss-table-wrap">
              <table className="ss-table ss-table--compact">
                <thead>
                  <tr><th scope="col">Product</th><th scope="col" className="num">Ordered</th><th scope="col" className="num">Received</th>
                    <th scope="col" className="num">Remaining</th><th scope="col" className="num">Unit price</th><th scope="col" className="num">Total</th></tr>
                </thead>
                <tbody>
                  {order.items.map((i) => (
                    <tr key={i.id}>
                      <td><div className="ss-cell-title">{i.productName}</div><div className="ss-cell-sub">{i.sku}</div></td>
                      <td className="num">{formatQty(i.quantityOrdered)}</td>
                      <td className="num">{formatQty(i.quantityReceived)}</td>
                      <td className="num">{formatQty(i.quantityRemaining)}</td>
                      <td className="num">{money(i.unitPrice)}</td>
                      <td className="num">{money(i.lineTotal)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <div className="ss-totals">
              <div className="ss-totals__row"><span>Subtotal</span><span>{money(order.subtotalAmount)}</span></div>
              <div className="ss-totals__row"><span>Tax</span><span>{money(order.taxAmount)}</span></div>
              <div className="ss-totals__row ss-totals__row--final"><span>Total</span><span>{money(order.totalAmount)}</span></div>
            </div>

            <h3 style={{ margin: "4px 0 0", fontSize: 16 }}>Goods receipts</h3>
            {order.receipts.length === 0 ? (
              <div className="ss-muted">Nothing has been received against this order yet.</div>
            ) : order.receipts.map((r) => (
              <div className="ss-receipt" key={r.id}>
                <div className="ss-receive-line__head">
                  <strong>{r.receiptNumber}</strong>
                  <span className="ss-muted">{formatDateTime(r.receivedAt)}{r.receivedByName ? ` · ${r.receivedByName}` : ""}</span>
                </div>
                {r.supplierInvoiceNumber && <div className="ss-cell-sub">Supplier invoice {r.supplierInvoiceNumber}</div>}
                <ul style={{ margin: 0, paddingLeft: 18 }}>
                  {r.lines.map((l) => (
                    <li key={`${r.id}-${l.purchaseOrderItemId}-${l.batchId}`}>
                      {l.productName}: {formatQty(l.quantity)} at {money(l.unitCost)}{l.expiryDate ? ` · expires ${formatDate(l.expiryDate)}` : ""}
                    </li>
                  ))}
                </ul>
                {r.notes && <div className="ss-cell-sub">{r.notes}</div>}
              </div>
            ))}
            {order.status === "DRAFT" && (
              <div className="ss-banner ss-banner--warn" role="status">This order is a draft. Goods can only be received once it has been sent to the supplier.</div>
            )}
          </div>
          <div className="ss-dialog__foot">
            <button type="button" className="ss-btn" onClick={onClose}>Close</button>
            {canReceive && receivable && (
              <button type="button" className="ss-btn ss-btn--primary" onClick={startReceive}>Receive goods</button>
            )}
          </div>
        </>
      )}

      {order && mode === "receive" && (
        <form onSubmit={submit} noValidate style={{ display: "flex", flexDirection: "column", minHeight: 0, flex: 1 }}>
          <div className="ss-dialog__scroll">
            {serverError && <div className="ss-banner ss-banner--error" role="alert">{serverError}</div>}
            {errors.form && <div className="ss-banner ss-banner--error" role="alert">{errors.form}</div>}
            <p style={{ margin: 0 }}>
              Enter what actually arrived. Leave a product empty if it was not delivered. A partial delivery is fine.
              Stock increases only when you save.
            </p>
            {open.map((it, idx) => {
              const l = line(it.id);
              return (
                <fieldset key={it.id} className="ss-receive-line" style={{ margin: 0 }} disabled={saving}>
                  <legend className="ss-sr">{it.productName}</legend>
                  <div className="ss-receive-line__head">
                    <div><div className="ss-cell-title">{it.productName}</div><div className="ss-cell-sub">{it.sku}</div></div>
                    <div className="ss-muted">Ordered {formatQty(it.quantityOrdered)} · remaining {formatQty(it.quantityRemaining)} · price {money(it.unitPrice)}</div>
                  </div>
                  <div className="ss-receive-line__grid">
                    <div className="ss-field">
                      <label htmlFor={`rq-${it.id}`}>Received now</label>
                      <input id={`rq-${it.id}`} className="ss-input" inputMode="decimal" value={l.qty} data-autofocus={idx === 0 ? "" : undefined}
                        onChange={(e) => patch(it.id, "qty", e.target.value)} aria-invalid={errors[`q${it.id}`] ? true : undefined} />
                    </div>
                    <div className="ss-field">
                      <label htmlFor={`rc-${it.id}`}>Unit cost</label>
                      <input id={`rc-${it.id}`} className="ss-input" inputMode="decimal" placeholder={String(it.unitPrice)} value={l.cost}
                        onChange={(e) => patch(it.id, "cost", e.target.value)} aria-invalid={errors[`c${it.id}`] ? true : undefined} />
                    </div>
                    <div className="ss-field">
                      <label htmlFor={`rb-${it.id}`}>Batch code</label>
                      <input id={`rb-${it.id}`} className="ss-input" maxLength={64} value={l.batch}
                        onChange={(e) => patch(it.id, "batch", e.target.value)} aria-invalid={errors[`b${it.id}`] ? true : undefined} />
                    </div>
                    <div className="ss-field">
                      <label htmlFor={`rm-${it.id}`}>Manufactured</label>
                      <input id={`rm-${it.id}`} type="date" className="ss-input" value={l.mfg} onChange={(e) => patch(it.id, "mfg", e.target.value)} />
                    </div>
                    <div className="ss-field">
                      <label htmlFor={`re-${it.id}`}>Expiry</label>
                      <input id={`re-${it.id}`} type="date" className="ss-input" value={l.exp}
                        onChange={(e) => patch(it.id, "exp", e.target.value)} aria-invalid={errors[`d${it.id}`] ? true : undefined} />
                    </div>
                  </div>
                  {err(`q${it.id}`)}{err(`c${it.id}`)}{err(`b${it.id}`)}{err(`d${it.id}`)}
                </fieldset>
              );
            })}
            <div className="ss-grid">
              <div className="ss-field">
                <label htmlFor="rcv-inv">Supplier invoice number</label>
                <input id="rcv-inv" className="ss-input" maxLength={60} value={invoiceNo} disabled={saving}
                  onChange={(e) => setInvoiceNo(e.target.value)} aria-invalid={errors.invoiceNo ? true : undefined} />
                {err("invoiceNo")}
              </div>
              <div className="ss-field">
                <label htmlFor="rcv-notes">Notes</label>
                <input id="rcv-notes" className="ss-input" maxLength={500} value={notes} disabled={saving}
                  onChange={(e) => setNotes(e.target.value)} />
                {err("notes")}
              </div>
            </div>
          </div>
          <div className="ss-dialog__foot">
            <button type="button" className="ss-btn" onClick={() => setMode("view")} disabled={saving}>Back</button>
            <button type="submit" className="ss-btn ss-btn--primary" disabled={saving}>{saving ? "Saving…" : "Save goods receipt"}</button>
          </div>
        </form>
      )}
    </Modal>
  );
}

// --------------------------------------------------------------------- page
export default function PurchasesPage() {
  const { storeId, role, currency = "INR" } = useStoreContext();
  // UI convenience only; the backend enforces access (owner: create; owner/manager: receive and view).
  const canView = role !== "CASHIER";
  const canCreate = role === undefined || role === "OWNER";
  const canReceive = role !== "CASHIER";

  const [status, setStatus] = useState<PurchaseOrderStatus | "">("");
  const [supplierId, setSupplierId] = useState("");
  const [page, setPage] = useState(0);
  const [state, setState] = useState<{ status: "loading" | "ready" | "error"; data: Paged<PurchaseOrderSummary> | null; error: string | null }>(
    { status: "loading", data: null, error: null });
  const [suppliers, setSuppliers] = useState<Supplier[]>([]);
  const [suppliersError, setSuppliersError] = useState<string | null>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const [creating, setCreating] = useState(false);
  const [openId, setOpenId] = useState<number | null>(null);
  const [notice, setNotice] = useNotice();
  const reload = useCallback(() => setReloadKey((k) => k + 1), []);

  useEffect(() => {
    if (storeId === null || !canView) return;
    const ac = new AbortController();
    listSuppliers(storeId, ac.signal)
      .then((s) => { setSuppliers(s); setSuppliersError(null); })
      .catch((e) => { if (!ac.signal.aborted) setSuppliersError((e as Error).message); });
    return () => ac.abort();
  }, [storeId, canView, reloadKey]);

  useEffect(() => {
    if (storeId === null || !canView) return;
    const ac = new AbortController();
    setState((s) => ({ ...s, status: "loading", error: null }));
    listPurchaseOrders(storeId, { status, supplierId, page, size: PAGE_SIZE }, ac.signal)
      .then((data) => setState({ status: "ready", data, error: null }))
      .catch((e) => { if (!ac.signal.aborted) setState((s) => ({ ...s, status: "error", error: (e as Error).message })); });
    return () => ac.abort();
  }, [storeId, canView, status, supplierId, page, reloadKey]);

  if (storeId === null) {
    return <div className="ss-state" role="status"><strong>No store selected.</strong> Sign in and choose a store to see purchases.</div>;
  }
  if (!canView) {
    return <div className="ss-state" role="status"><strong>Purchases are for owners and managers.</strong> Ask one of them to place or receive orders.</div>;
  }

  const data = state.data;
  const filtered = !!(status || supplierId);

  return (
    <div className="ss-page">
      <div className="ss-page__head">
        <div>
          <h2 className="ss-page__title">Purchases</h2>
          <p className="ss-page__sub" aria-live="polite">
            {data && state.status !== "error" ? `${data.totalItems} purchase order${data.totalItems === 1 ? "" : "s"}${filtered ? " match your filters" : ""}` : " "}
          </p>
        </div>
        {canCreate && (
          <button type="button" className="ss-btn ss-btn--primary" onClick={() => setCreating(true)}>+ New purchase order</button>
        )}
      </div>

      {notice && <div className="ss-banner ss-banner--ok" role="status">{notice}</div>}
      {suppliersError && <div className="ss-banner ss-banner--warn" role="status">Suppliers could not be loaded: {suppliersError}</div>}

      <div className="ss-toolbar">
        <div className="ss-field">
          <label htmlFor="po-f-status" className="ss-sr">Filter by status</label>
          <select id="po-f-status" className="ss-input" value={status} onChange={(e) => { setStatus(e.target.value as PurchaseOrderStatus | ""); setPage(0); }}>
            <option value="">All statuses</option>
            {STATUSES.map((s) => <option key={s} value={s}>{PO_STATUS_LABEL[s]}</option>)}
          </select>
        </div>
        <div className="ss-field">
          <label htmlFor="po-f-supplier" className="ss-sr">Filter by supplier</label>
          <select id="po-f-supplier" className="ss-input" value={supplierId} onChange={(e) => { setSupplierId(e.target.value); setPage(0); }}>
            <option value="">All suppliers</option>
            {suppliers.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
          </select>
        </div>
      </div>

      {state.status === "error" && (
        <div className="ss-banner ss-banner--error" role="alert">
          <span>{state.error}</span><button type="button" className="ss-btn" onClick={reload}>Try again</button>
        </div>
      )}
      {state.status === "loading" && !data && <div className="ss-state" role="status">Loading purchase orders…</div>}
      {state.status === "ready" && data && data.items.length === 0 && (
        <div className="ss-state">
          {filtered ? (
            <><strong>No purchase orders match your filters.</strong>
              <button type="button" className="ss-btn" onClick={() => { setStatus(""); setSupplierId(""); setPage(0); }}>Clear filters</button></>
          ) : (
            <><strong>No purchase orders yet.</strong>{canCreate ? "Create your first order to restock from a supplier." : "The owner creates purchase orders."}</>
          )}
        </div>
      )}

      {data && data.items.length > 0 && (
        <>
          <div className={"ss-card ss-table-wrap" + (state.status === "loading" ? " is-stale" : "")} aria-busy={state.status === "loading"}>
            <table className="ss-table">
              <thead>
                <tr><th scope="col">Order</th><th scope="col">Supplier</th><th scope="col">Status</th><th scope="col">Ordered</th>
                  <th scope="col">Expected</th><th scope="col" className="num">Total</th><th scope="col"><span className="ss-sr">Actions</span></th></tr>
              </thead>
              <tbody>
                {data.items.map((o) => (
                  <tr key={o.id}>
                    <td><span className="ss-cell-title">{o.poNumber}</span></td>
                    <td>{o.supplierName}</td>
                    <td>{statusBadge(o.status)}</td>
                    <td>{formatDate(o.orderDate)}</td>
                    <td>{formatDate(o.expectedDeliveryDate)}</td>
                    <td className="num">{formatMoney(o.totalAmount, currency)}</td>
                    <td className="num">
                      <button type="button" className="ss-btn ss-btn--small" onClick={() => setOpenId(o.id)} aria-label={`Open ${o.poNumber}`}>
                        {canReceive && (o.status === "ORDERED" || o.status === "PARTIALLY_RECEIVED") ? "Receive / view" : "View"}
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {data.totalPages > 1 && (
            <div className="ss-pagination">
              <span className="ss-muted">Page {data.page + 1} of {data.totalPages}</span>
              <div>
                <button type="button" className="ss-btn" disabled={page <= 0} onClick={() => setPage((p) => p - 1)}>Previous</button>
                <button type="button" className="ss-btn" disabled={page + 1 >= data.totalPages} onClick={() => setPage((p) => p + 1)}>Next</button>
              </div>
            </div>
          )}
        </>
      )}

      {creating && (
        <NewOrderDialog storeId={storeId} suppliers={suppliers} currency={currency} onClose={() => setCreating(false)}
          onCreated={(m) => { setCreating(false); setNotice(m); setPage(0); reload(); }} />
      )}
      {openId !== null && (
        <OrderDialog storeId={storeId} orderId={openId} currency={currency} canReceive={canReceive}
          onClose={() => setOpenId(null)} onChanged={reload} />
      )}
    </div>
  );
}
