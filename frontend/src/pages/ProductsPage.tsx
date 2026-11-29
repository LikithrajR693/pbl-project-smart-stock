import { useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from "react";
import { Link } from "react-router-dom";
import {
  ApiError, STATUS_LABEL, createProduct, deactivateProduct, formatMoney, formatQty, getProduct,
  listStock, updateProduct, useStoreContext,
  type ProductDetail, type ProductInput, type StockRow,
} from "../api/stockApi";
import "./pages.css";

// ------------------------------------------------------------------ helpers
function useDebounced<T>(value: T, ms: number): T {
  const [v, setV] = useState(value);
  useEffect(() => {
    const t = setTimeout(() => setV(value), ms);
    return () => clearTimeout(t);
  }, [value, ms]);
  return v;
}

interface FormValues {
  name: string; sku: string; categoryId: string; unit: string;
  purchasePrice: string; sellingPrice: string; minStockLevel: string; leadTimeDays: string;
}
const EMPTY: FormValues = {
  name: "", sku: "", categoryId: "", unit: "pcs", purchasePrice: "", sellingPrice: "", minStockLevel: "0", leadTimeDays: "",
};

const money = /^\d{1,10}(\.\d{1,2})?$/;
const qty = /^\d{1,11}(\.\d{1,3})?$/;

export function validateProduct(v: FormValues): Record<string, string> {
  const e: Record<string, string> = {};
  if (!v.name.trim()) e.name = "Enter a product name.";
  else if (v.name.trim().length > 150) e.name = "Name must be 150 characters or fewer.";
  if (!v.sku.trim()) e.sku = "Enter a SKU.";
  else if (v.sku.trim().length > 64) e.sku = "SKU must be 64 characters or fewer.";
  if (!v.unit.trim()) e.unit = "Enter a unit, for example kg, litre or pcs.";
  else if (v.unit.trim().length > 20) e.unit = "Unit must be 20 characters or fewer.";
  if (!money.test(v.purchasePrice.trim())) e.purchasePrice = "Enter a price of 0 or more, up to 2 decimals.";
  if (!money.test(v.sellingPrice.trim())) e.sellingPrice = "Enter a price of 0 or more, up to 2 decimals.";
  if (!qty.test(v.minStockLevel.trim())) e.minStockLevel = "Enter 0 or more, up to 3 decimals.";
  if (v.leadTimeDays.trim()
    && (!/^\d{1,3}$/.test(v.leadTimeDays.trim()) || Number(v.leadTimeDays) > 365)) {
    e.leadTimeDays = "Enter whole days, 0 to 365.";
  }
  return e;
}

function toInput(v: FormValues, supplierId: number | null): ProductInput {
  return {
    name: v.name.trim(),
    sku: v.sku.trim(),
    categoryId: v.categoryId ? Number(v.categoryId) : null,
    unit: v.unit.trim(),
    purchasePrice: Number(v.purchasePrice),
    sellingPrice: Number(v.sellingPrice),
    minStockLevel: Number(v.minStockLevel),
    supplierId, // kept as loaded: this form does not edit suppliers, and an edit must not clear one
    leadTimeDays: v.leadTimeDays.trim() ? Number(v.leadTimeDays) : null,
  };
}

function fromDetail(p: ProductDetail): FormValues {
  return {
    name: p.name, sku: p.sku, categoryId: p.categoryId === null ? "" : String(p.categoryId), unit: p.unit,
    purchasePrice: String(p.purchasePrice), sellingPrice: String(p.sellingPrice),
    minStockLevel: String(p.minStockLevel), leadTimeDays: p.leadTimeDays === null ? "" : String(p.leadTimeDays),
  };
}

// ------------------------------------------------------------------- dialog
interface DialogProps {
  storeId: number;
  productId: number | null; // null = add
  categories: [number, string][];
  currency: string;
  onClose: () => void;
  onSaved: (message: string) => void;
}

function ProductDialog({ storeId, productId, categories, currency, onClose, onSaved }: DialogProps) {
  const isEdit = productId !== null;
  const [values, setValues] = useState<FormValues>(EMPTY);
  const [supplierId, setSupplierId] = useState<number | null>(null);
  const [loading, setLoading] = useState(isEdit);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [serverError, setServerError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [confirmingDeactivate, setConfirmingDeactivate] = useState(false);
  const dialogRef = useRef<HTMLDivElement>(null);
  const firstFieldRef = useRef<HTMLInputElement>(null);
  const opener = useRef<Element | null>(document.activeElement);

  useEffect(() => {
    if (productId === null) return;
    const ac = new AbortController();
    getProduct(storeId, productId, ac.signal)
      .then((p) => { setValues(fromDetail(p)); setSupplierId(p.supplierId); setLoading(false); })
      .catch((e) => { if (!ac.signal.aborted) { setLoadError((e as Error).message); setLoading(false); } });
    return () => ac.abort();
  }, [storeId, productId]);

  useEffect(() => {
    if (!loading && !loadError) firstFieldRef.current?.focus();
  }, [loading, loadError]);

  useEffect(() => {
    const el = opener.current as HTMLElement | null;
    return () => el?.focus?.();
  }, []);

  const set = (k: keyof FormValues) => (e: { target: { value: string } }) => {
    setValues((v) => ({ ...v, [k]: e.target.value }));
    setErrors((er) => (er[k] ? { ...er, [k]: "" } : er));
  };

  // Key handling is on the document, not the dialog element: while a save is running the focused
  // button becomes disabled and the browser moves focus to <body>, so element-level handlers would miss keys.
  const savingRef = useRef(saving);
  savingRef.current = saving;
  const closeRef = useRef(onClose);
  closeRef.current = onClose;
  useEffect(() => {
    const onKey = (e: globalThis.KeyboardEvent) => {
      if (e.key === "Escape" && !savingRef.current) { closeRef.current(); return; }
      if (e.key !== "Tab" || !dialogRef.current) return;
      const f = Array.from(dialogRef.current.querySelectorAll<HTMLElement>(
        'a[href],button:not([disabled]),input:not([disabled]),select:not([disabled]),textarea:not([disabled])'));
      if (!f.length) return;
      const first = f[0], last = f[f.length - 1];
      const active = document.activeElement;
      if (!dialogRef.current.contains(active)) { e.preventDefault(); first.focus(); }
      else if (e.shiftKey && active === first) { e.preventDefault(); last.focus(); }
      else if (!e.shiftKey && active === last) { e.preventDefault(); first.focus(); }
    };
    document.addEventListener("keydown", onKey);
    return () => document.removeEventListener("keydown", onKey);
  }, []);

  // After a failed save the form is enabled again; put focus back inside the dialog.
  const wasSaving = useRef(false);
  useEffect(() => {
    if (wasSaving.current && !saving) submitRef.current?.focus();
    wasSaving.current = saving;
  }, [saving]);
  const submitRef = useRef<HTMLButtonElement>(null);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (saving) return;
    const errs = validateProduct(values);
    setErrors(errs);
    setServerError(null);
    if (Object.keys(errs).length) return;
    setSaving(true);
    try {
      const input = toInput(values, supplierId);
      if (isEdit) await updateProduct(storeId, productId as number, input);
      else await createProduct(storeId, input);
      onSaved(isEdit ? `Saved changes to ${input.name}.`
        : `Added ${input.name}. Its stock stays at 0 until opening stock is recorded.`);
    } catch (err) {
      const ae = err as ApiError;
      setServerError(ae.message);
      if (ae.status === 409) setErrors((x) => ({ ...x, sku: "This SKU may already be in use." }));
      setSaving(false);
    }
  };

  const doDeactivate = async () => {
    if (saving || productId === null) return;
    setSaving(true);
    setServerError(null);
    try {
      await deactivateProduct(storeId, productId);
      onSaved(`Deactivated ${values.name}. It is not deleted; its history is kept.`);
    } catch (err) {
      setServerError((err as Error).message);
      setSaving(false);
      setConfirmingDeactivate(false);
    }
  };

  const sellsAtLoss = money.test(values.purchasePrice.trim()) && money.test(values.sellingPrice.trim())
    && Number(values.sellingPrice) < Number(values.purchasePrice);
  const titleId = "product-dialog-title";
  const field = (id: keyof FormValues, label: string, props: Record<string, unknown> = {}, hint?: string) => (
    <div className="ss-field">
      <label htmlFor={`pf-${id}`}>{label}</label>
      <input
        id={`pf-${id}`} className="ss-input" value={values[id]} onChange={set(id)} disabled={saving}
        aria-invalid={errors[id] ? true : undefined}
        aria-describedby={errors[id] ? `pf-${id}-err` : hint ? `pf-${id}-hint` : undefined}
        ref={id === "name" ? firstFieldRef : undefined}
        {...props}
      />
      {hint && !errors[id] && <div className="ss-hint" id={`pf-${id}-hint`}>{hint}</div>}
      {errors[id] && <div className="ss-error-text" id={`pf-${id}-err`} role="alert">{errors[id]}</div>}
    </div>
  );

  return (
    <div className="ss-backdrop" onMouseDown={(e) => { if (e.target === e.currentTarget && !saving) onClose(); }}>
      <div className="ss-dialog" role="dialog" aria-modal="true" aria-labelledby={titleId} ref={dialogRef}>
        <div className="ss-dialog__head">
          <h2 id={titleId}>{isEdit ? "Edit product" : "Add product"}</h2>
          <button type="button" className="ss-btn ss-btn--ghost" onClick={onClose} disabled={saving} aria-label="Close dialog">✕</button>
        </div>

        {loading && <div className="ss-state" role="status">Loading product…</div>}
        {loadError && (
          <div className="ss-dialog__body">
            <div className="ss-banner ss-banner--error" role="alert">{loadError}</div>
            <div className="ss-dialog__foot"><button type="button" className="ss-btn" onClick={onClose}>Close</button></div>
          </div>
        )}

        {!loading && !loadError && (
          <form onSubmit={submit} noValidate>
            <div className="ss-dialog__body">
              {serverError && <div className="ss-banner ss-banner--error" role="alert">{serverError}</div>}
              <div className="ss-grid">
                {field("name", "Product name *", { maxLength: 200, autoComplete: "off" })}
                {field("sku", "SKU *", { maxLength: 64, autoComplete: "off" })}
                <div className="ss-field">
                  <label htmlFor="pf-categoryId">Category</label>
                  <select id="pf-categoryId" className="ss-input" value={values.categoryId} onChange={set("categoryId")} disabled={saving}>
                    <option value="">No category</option>
                    {categories.map(([id, name]) => <option key={id} value={id}>{name}</option>)}
                  </select>
                </div>
                {field("unit", "Unit *", { maxLength: 20 }, "For example kg, litre, pcs")}
                {field("purchasePrice", `Purchase price (${currency}) *`, { inputMode: "decimal" }, "What you pay the supplier per unit")}
                {field("sellingPrice", `Selling price (${currency}) *`, { inputMode: "decimal" }, "What the customer pays per unit")}
                {field("minStockLevel", "Minimum stock level", { inputMode: "decimal" }, "You are warned when stock falls to this level or below")}
                {field("leadTimeDays", "Delivery time (days)", { inputMode: "numeric" }, "Optional. Overrides the supplier's usual delivery time")}
              </div>
              {sellsAtLoss && (
                <div className="ss-banner ss-banner--warn" role="status">
                  The selling price is below the purchase price, so each sale would lose money. You can still save.
                </div>
              )}
              {isEdit && (
                <div className="ss-danger-zone">
                  {!confirmingDeactivate ? (
                    <button type="button" className="ss-btn ss-btn--danger-ghost" onClick={() => setConfirmingDeactivate(true)} disabled={saving}>
                      Deactivate product
                    </button>
                  ) : (
                    <div className="ss-confirm" role="alertdialog" aria-label="Confirm deactivation">
                      <span>Deactivate this product? It is deactivated, not deleted; its history is kept.</span>
                      <button type="button" className="ss-btn ss-btn--danger" onClick={doDeactivate} disabled={saving}>Yes, deactivate</button>
                      <button type="button" className="ss-btn" onClick={() => setConfirmingDeactivate(false)} disabled={saving}>Cancel</button>
                    </div>
                  )}
                </div>
              )}
            </div>
            <div className="ss-dialog__foot">
              <button type="button" className="ss-btn" onClick={onClose} disabled={saving}>Cancel</button>
              <button type="submit" className="ss-btn ss-btn--primary" disabled={saving} ref={submitRef}>
                {saving ? "Saving…" : isEdit ? "Save changes" : "Add product"}
              </button>
            </div>
          </form>
        )}
      </div>
    </div>
  );
}

// --------------------------------------------------------------------- page
type LoadState = { status: "loading" | "ready" | "error"; rows: StockRow[]; error: string | null };

export default function ProductsPage() {
  const { storeId, role, currency = "INR" } = useStoreContext();
  const canEdit = role ? role !== "CASHIER" : true; // UI convenience only; the backend enforces access

  const [search, setSearch] = useState("");
  const [categoryId, setCategoryId] = useState("");
  const [lowOnly, setLowOnly] = useState(false);
  const debouncedSearch = useDebounced(search, 300);
  const [state, setState] = useState<LoadState>({ status: "loading", rows: [], error: null });
  const [categories, setCategories] = useState<Map<number, string>>(new Map());
  const [reloadKey, setReloadKey] = useState(0);
  const [dialog, setDialog] = useState<{ productId: number | null } | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  useEffect(() => {
    if (storeId === null) return;
    const ac = new AbortController();
    setState((s) => ({ ...s, status: "loading", error: null }));
    listStock(storeId, { search: debouncedSearch, categoryId, lowOnly }, ac.signal)
      .then((rows) => {
        setState({ status: "ready", rows, error: null });
        // Category options are collected from every result seen, so they survive filtering.
        setCategories((prev) => {
          const next = new Map(prev);
          rows.forEach((r) => { if (r.categoryId !== null && r.categoryName) next.set(r.categoryId, r.categoryName); });
          return next.size === prev.size ? prev : next;
        });
      })
      .catch((e) => {
        if (ac.signal.aborted) return;
        setState((s) => ({ ...s, status: "error", error: (e as Error).message }));
      });
    return () => ac.abort();
  }, [storeId, debouncedSearch, categoryId, lowOnly, reloadKey]);

  useEffect(() => {
    if (!notice) return;
    const t = setTimeout(() => setNotice(null), 6000);
    return () => clearTimeout(t);
  }, [notice]);

  const categoryList = useMemo(
    () => Array.from(categories.entries()).sort((a, b) => a[1].localeCompare(b[1])),
    [categories],
  );
  const counts = useMemo(() => ({
    low: state.rows.filter((r) => r.status === "LOW").length,
    out: state.rows.filter((r) => r.status === "OUT_OF_STOCK").length,
  }), [state.rows]);
  const filtered = !!(debouncedSearch.trim() || categoryId || lowOnly);
  const retry = useCallback(() => setReloadKey((k) => k + 1), []);

  if (storeId === null) {
    return (
      <div className="ss-state" role="status">
        <strong>No store selected.</strong> Sign in and choose a store to see its products.
      </div>
    );
  }

  return (
    <div className="ss-page">
      <div className="ss-page__head">
        <div>
          <h2 className="ss-page__title">Products</h2>
          <p className="ss-page__sub" aria-live="polite">
            {state.status === "ready"
              ? `${state.rows.length} product${state.rows.length === 1 ? "" : "s"}${filtered ? " match your filters" : ""}`
                + (counts.out || counts.low ? ` · ${counts.out} out of stock · ${counts.low} low` : "")
              : " "}
          </p>
        </div>
        {canEdit && (
          <button type="button" className="ss-btn ss-btn--primary" onClick={() => setDialog({ productId: null })}>
            + Add product
          </button>
        )}
      </div>

      {notice && <div className="ss-banner ss-banner--ok" role="status">{notice}</div>}

      <div className="ss-toolbar">
        <div className="ss-field ss-field--grow">
          <label htmlFor="product-search" className="ss-sr">Search products</label>
          <input id="product-search" type="search" className="ss-input" placeholder="Search by name or SKU"
            value={search} onChange={(e) => setSearch(e.target.value)} />
        </div>
        <div className="ss-field">
          <label htmlFor="product-category" className="ss-sr">Filter by category</label>
          <select id="product-category" className="ss-input" value={categoryId} onChange={(e) => setCategoryId(e.target.value)}>
            <option value="">All categories</option>
            {categoryList.map(([id, name]) => <option key={id} value={id}>{name}</option>)}
          </select>
        </div>
        <label className="ss-check">
          <input type="checkbox" checked={lowOnly} onChange={(e) => setLowOnly(e.target.checked)} />
          Low or out of stock only
        </label>
      </div>

      {state.status === "error" && (
        <div className="ss-banner ss-banner--error" role="alert">
          <span>{state.error}</span>
          <button type="button" className="ss-btn" onClick={retry}>Try again</button>
        </div>
      )}

      {state.status === "loading" && state.rows.length === 0 && (
        <div className="ss-state" role="status">Loading products…</div>
      )}

      {state.status === "ready" && state.rows.length === 0 && (
        <div className="ss-state">
          {filtered ? (
            <>
              <strong>No products match your filters.</strong>
              <button type="button" className="ss-btn" onClick={() => { setSearch(""); setCategoryId(""); setLowOnly(false); }}>
                Clear filters
              </button>
            </>
          ) : (
            <>
              <strong>No products yet.</strong>
              {canEdit ? "Add your first product to start tracking stock." : "A manager or owner needs to add products."}
            </>
          )}
        </div>
      )}

      {state.rows.length > 0 && (
        <div className={"ss-card ss-table-wrap" + (state.status === "loading" ? " is-stale" : "")} aria-busy={state.status === "loading"}>
          <table className="ss-table">
            <thead>
              <tr>
                <th scope="col">Product</th>
                <th scope="col">Category</th>
                <th scope="col" className="num">Current stock</th>
                <th scope="col" className="num">Minimum</th>
                <th scope="col">Status</th>
                <th scope="col" className="num">Selling price</th>
                {canEdit && <th scope="col"><span className="ss-sr">Actions</span></th>}
              </tr>
            </thead>
            <tbody>
              {state.rows.map((r) => (
                <tr key={r.productId}>
                  <td>
                    <Link to={`/inventory?productId=${r.productId}`} className="ss-product-link">
                      <div className="ss-cell-title">{r.name}</div>
                      <div className="ss-cell-sub">{r.sku} · View movements</div>
                    </Link>
                  </td>
                  <td>{r.categoryName ?? <span className="ss-muted">None</span>}</td>
                  <td className="num"><strong>{formatQty(r.currentStock)}</strong> <span className="ss-muted">{r.unit}</span></td>
                  <td className="num">{formatQty(r.minStockLevel)} <span className="ss-muted">{r.unit}</span></td>
                  <td>
                    <span className={`ss-badge ss-badge--${r.status === "OK" ? "ok" : r.status === "LOW" ? "low" : "out"}`}>
                      {STATUS_LABEL[r.status]}
                    </span>
                  </td>
                  <td className="num">{formatMoney(r.sellingPrice, currency)}</td>
                  {canEdit && (
                    <td className="num">
                      <button type="button" className="ss-btn ss-btn--small" aria-label={`Edit ${r.name}`}
                        onClick={() => setDialog({ productId: r.productId })}>Edit</button>
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      {dialog && (
        <ProductDialog
          storeId={storeId}
          productId={dialog.productId}
          categories={categoryList}
          currency={currency}
          onClose={() => setDialog(null)}
          onSaved={(m) => { setDialog(null); setNotice(m); retry(); }}
        />
      )}
    </div>
  );
}
