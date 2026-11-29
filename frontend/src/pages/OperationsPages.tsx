import { useEffect, useState, type FormEvent, type ReactNode } from "react";
import { ApiError, listStock, request, useStoreContext, type StockRow } from "../api/stockApi";
import { fetchDashboard, type AlertItem, type Dashboard } from "../api/dashboardApi";
import { getStoreSettings, updateStoreSettings, type StoreSettings, type StoreSettingsInput } from "../api/storeSettingsApi";
import "./pages.css";

type LoadState<T> =
  | { status: "loading" }
  | { status: "error"; message: string }
  | { status: "ready"; data: T };

function PageFrame({ title, subtitle, children }: { title: string; subtitle: string; children: ReactNode }) {
  return (
    <section className="ss-page">
      <header className="ss-page__head">
        <div>
          <h1 className="ss-page__title">{title}</h1>
          <p className="ss-page__sub">{subtitle}</p>
        </div>
      </header>
      {children}
    </section>
  );
}

function LoadMessage<T>({ state, retry }: { state: LoadState<T>; retry: () => void }) {
  if (state.status === "loading") return <div className="ss-state" role="status">Loading store data…</div>;
  if (state.status === "error") return (
    <div className="ss-state" role="alert">
      <strong>Could not load this section</strong>
      <span>{state.message}</span>
      <button className="ss-btn" type="button" onClick={retry}>Try again</button>
    </div>
  );
  return null;
}

export function AlertsPage() {
  const { storeId } = useStoreContext();
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<LoadState<Dashboard>>({ status: "loading" });

  useEffect(() => {
    if (storeId === null) return;
    const controller = new AbortController();
    fetchDashboard(storeId, 30, 50, controller.signal)
      .then((data) => setState({ status: "ready", data }))
      .catch((error: Error) => {
        if (error.name !== "AbortError") {
          setState({ status: "error", message: error instanceof ApiError ? error.message : "Something went wrong." });
        }
      });
    return () => controller.abort();
  }, [storeId, attempt]);

  return (
    <PageFrame title="Stock alerts" subtitle="Products needing attention, based on recorded stock and recent sales.">
      {storeId === null && <div className="ss-state" role="alert">Select a store to view its stock alerts.</div>}
      {storeId !== null && <LoadMessage state={state} retry={() => { setState({ status: "loading" }); setAttempt((value) => value + 1); }} />}
      {state.status === "ready" && <AlertContent alerts={state.data.alerts ?? []} counts={state.data.alertCounts} />}
    </PageFrame>
  );
}

function AlertContent({ alerts, counts }: { alerts: AlertItem[]; counts: Dashboard["alertCounts"] }) {
  const critical = alerts.filter((alert) => alert.level === "CRITICAL");
  const low = alerts.filter((alert) => alert.level === "LOW");
  return (
    <>
      <div className="ss-ops-stats">
        <Stat label="Critical products" value={counts?.critical ?? critical.length} tone="critical" />
        <Stat label="Low-stock products" value={counts?.low ?? low.length} tone="warning" />
      </div>
      {alerts.length === 0 ? (
        <div className="ss-state"><strong>No stock alerts</strong><span>Nothing is below its recorded replenishment threshold.</span></div>
      ) : (
        <div className="ss-ops-alerts">
          {critical.length > 0 && <AlertGroup title="Critical" items={critical} />}
          {low.length > 0 && <AlertGroup title="Low stock" items={low} />}
          {(counts?.critical ?? critical.length) > critical.length || (counts?.low ?? low.length) > low.length
            ? <p className="ss-hint">The list shows up to 50 products in each severity group; counts include all matching products.</p>
            : null}
        </div>
      )}
      <p className="ss-hint">Alerts are rule-based, using recent confirmed sales, stock on hand, minimum levels and supplier lead time; they are not demand forecasts.</p>
    </>
  );
}

function Stat({ label, value, tone }: { label: string; value: string | number; tone?: "critical" | "warning" }) {
  return <div className={`ss-ops-stat${tone ? ` ss-ops-stat--${tone}` : ""}`}><span>{label}</span><strong>{value}</strong></div>;
}

function AlertGroup({ title, items }: { title: string; items: AlertItem[] }) {
  return (
    <section className="ss-card ss-ops-card">
      <h2>{title}</h2>
      <ul className="ss-ops-alert-list">
        {items.map((alert, index) => (
          <li key={`${alert.productId ?? alert.name}-${index}`}>
            <div className="ss-ops-alert-main">
              <strong>{alert.name}</strong>
              <span>{alert.sku || "SKU not set"}{alert.unit ? ` · ${alert.unit}` : ""}</span>
              {alert.reason && <small>{alert.reason}</small>}
            </div>
            <div className="ss-ops-alert-facts">
              <strong>{alert.quantity === null ? "–" : `${alert.quantity} ${alert.unit}`}</strong>
              {alert.minStockLevel !== null && <span>Minimum {alert.minStockLevel}</span>}
              {alert.daysOfStockLeft !== null && <span>{alert.daysOfStockLeft} days left</span>}
              {alert.leadTimeDays !== null && <span>{alert.leadTimeDays}-day lead time</span>}
            </div>
          </li>
        ))}
      </ul>
    </section>
  );
}

type FinanceReport = {
  from: string;
  to: string;
  currency: string;
  summary: {
    grossSales: number;
    salesReturns: number;
    netRevenue: number;
    costOfGoodsSold: number;
    grossProfit: number;
    grossMarginPercent: number | null;
    stockWriteOffs: number;
    operatingExpenses: number;
    netProfit: number;
    netMarginPercent: number | null;
  };
  memo: { invoiceCount: number; discountsGiven: number; taxCollected: number };
  operatingExpensesByCategory: { category: string; amount: number }[];
  basis: string;
};

type ProductProfit = {
  productId: number;
  productName: string;
  sku: string;
  unitsSold: number;
  revenue: number;
  costOfGoodsSold: number;
  grossProfit: number;
  grossMarginPercent: number | null;
  writeOffCost: number;
  profitAfterWriteOffs: number;
  result: "PROFIT" | "LOSS" | "BREAK_EVEN";
};

type AnalyticsData = { report: FinanceReport; products: ProductProfit[] };

function monthStart() {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, "0")}-01`;
}

function todayLocal() {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, "0")}-${String(now.getDate()).padStart(2, "0")}`;
}

const isFinanceReport = (value: unknown): value is FinanceReport => {
  if (typeof value !== "object" || value === null) return false;
  const report = value as Partial<FinanceReport>;
  const summary = report.summary;
  const memo = report.memo;
  const moneyFields: (keyof FinanceReport["summary"])[] = [
    "grossSales", "salesReturns", "netRevenue", "costOfGoodsSold", "grossProfit",
    "grossMarginPercent", "stockWriteOffs", "operatingExpenses", "netProfit", "netMarginPercent",
  ];
  return typeof report.from === "string" && typeof report.to === "string"
    && typeof report.currency === "string" && typeof report.basis === "string"
    && typeof summary === "object" && summary !== null
    && moneyFields.every((field) => summary[field] === null || typeof summary[field] === "number")
    && typeof memo === "object" && memo !== null && typeof memo.invoiceCount === "number"
    && typeof memo.discountsGiven === "number" && typeof memo.taxCollected === "number"
    && Array.isArray(report.operatingExpensesByCategory)
    && report.operatingExpensesByCategory.every((row) => typeof row.category === "string" && typeof row.amount === "number");
};

const currencyText = (value: number | null | undefined, currency: string) => value == null
  ? "–"
  : `${currency} ${new Intl.NumberFormat("en-IN", { maximumFractionDigits: 2 }).format(value)}`;

const isProductProfitResponse = (value: unknown): value is { products: ProductProfit[] } => {
  if (typeof value !== "object" || value === null || !Array.isArray((value as { products?: unknown }).products)) return false;
  return (value as { products: unknown[] }).products.every((item) => {
    if (typeof item !== "object" || item === null) return false;
    const row = item as Partial<ProductProfit>;
    return typeof row.productId === "number" && typeof row.productName === "string"
      && typeof row.sku === "string" && typeof row.unitsSold === "number"
      && typeof row.revenue === "number" && typeof row.costOfGoodsSold === "number"
      && typeof row.grossProfit === "number" && (row.grossMarginPercent === null || typeof row.grossMarginPercent === "number")
      && typeof row.writeOffCost === "number" && typeof row.profitAfterWriteOffs === "number"
      && (row.result === "PROFIT" || row.result === "LOSS" || row.result === "BREAK_EVEN");
  });
};

export function AnalyticsPage() {
  const { storeId, currency = "INR" } = useStoreContext();
  const [from, setFrom] = useState(monthStart);
  const [to, setTo] = useState(todayLocal);
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<LoadState<AnalyticsData>>({ status: "loading" });
  const dateError = !from || !to || to < from;

  useEffect(() => {
    if (storeId === null || !from || !to || to < from) return;
    const controller = new AbortController();
    const query = new URLSearchParams({ from, to });
    Promise.all([
      request<unknown>(`/api/stores/${storeId}/finance/profit-loss?${query}`, { signal: controller.signal }),
      request<unknown>(`/api/stores/${storeId}/finance/product-profit?${query}`, { signal: controller.signal }),
    ])
      .then(([financeResponse, productResponse]) => {
        if (!isFinanceReport(financeResponse)) throw new ApiError(200, "The server returned an unexpected finance report.");
        if (!isProductProfitResponse(productResponse)) throw new ApiError(200, "The server returned an unexpected product-profit report.");
        setState({ status: "ready", data: { report: financeResponse, products: productResponse.products } });
      })
      .catch((error: Error) => {
        if (error.name !== "AbortError") {
          setState({ status: "error", message: error instanceof ApiError ? error.message : "Something went wrong." });
        }
      });
    return () => controller.abort();
  }, [storeId, from, to, attempt]);

  const analytics = state.status === "ready" && !dateError ? state.data : null;
  const report = analytics?.report ?? null;
  const money = (value: number | null | undefined) => currencyText(value, report?.currency ?? currency);
  return (
    <PageFrame title="Analytics" subtitle="Owner-only profit and loss from confirmed invoices, stock write-offs and recorded expenses.">
      <div className="ss-toolbar ss-ops-date-range">
        <div className="ss-field"><label htmlFor="analytics-from">From</label><input id="analytics-from" className="ss-input" type="date" required value={from} max={to} onChange={(event) => { setState({ status: "loading" }); setFrom(event.target.value); }} /></div>
        <div className="ss-field"><label htmlFor="analytics-to">To</label><input id="analytics-to" className="ss-input" type="date" required value={to} min={from} onChange={(event) => { setState({ status: "loading" }); setTo(event.target.value); }} /></div>
      </div>
      {storeId === null && <div className="ss-state" role="alert">Select a store to view analytics.</div>}
      {storeId !== null && dateError && <div className="ss-state" role="alert">Choose a valid date range with the end date on or after the start date.</div>}
      {storeId !== null && !dateError && <LoadMessage state={state} retry={() => { setState({ status: "loading" }); setAttempt((value) => value + 1); }} />}
      {report && (
        <>
          <div className="ss-ops-stats ss-ops-stats--finance">
            <Stat label="Net revenue" value={money(report.summary.netRevenue)} />
            <Stat label="Gross profit" value={money(report.summary.grossProfit)} />
            <Stat label="Net profit" value={money(report.summary.netProfit)} tone={report.summary.netProfit < 0 ? "critical" : undefined} />
          </div>
          <section className="ss-card ss-ops-card">
            <h2>Profit and loss · {report.from} to {report.to}</h2>
            <dl className="ss-ops-ledger">
              <dt>Gross sales</dt><dd>{money(report.summary.grossSales)}</dd>
              <dt>Sales returns</dt><dd>−{money(report.summary.salesReturns)}</dd>
              <dt>Net revenue</dt><dd>{money(report.summary.netRevenue)}</dd>
              <dt>Cost of goods sold</dt><dd>−{money(report.summary.costOfGoodsSold)}</dd>
              <dt>Gross profit</dt><dd>{money(report.summary.grossProfit)}{report.summary.grossMarginPercent !== null && ` · ${report.summary.grossMarginPercent}% margin`}</dd>
              <dt>Stock write-offs</dt><dd>−{money(report.summary.stockWriteOffs)}</dd>
              <dt>Operating expenses</dt><dd>−{money(report.summary.operatingExpenses)}</dd>
              <dt>Net profit</dt><dd className={report.summary.netProfit < 0 ? "is-loss" : ""}>{money(report.summary.netProfit)}{report.summary.netMarginPercent !== null && ` · ${report.summary.netMarginPercent}% margin`}</dd>
            </dl>
          </section>
          <section className="ss-card ss-ops-card">
            <h2>Sales context</h2>
            <dl className="ss-ops-ledger">
              <dt>Confirmed invoices</dt><dd>{report.memo.invoiceCount}</dd>
              <dt>Discounts given</dt><dd>{money(report.memo.discountsGiven)}</dd>
              <dt>Tax collected (not revenue)</dt><dd>{money(report.memo.taxCollected)}</dd>
            </dl>
          </section>
          <section className="ss-card ss-ops-card">
            <h2>Operating expenses by category</h2>
            {report.operatingExpensesByCategory.length === 0
              ? <p className="ss-muted">No operating expenses were recorded for this period.</p>
              : <ul className="ss-ops-category-list">{report.operatingExpensesByCategory.map((row) => (
                <li key={row.category}>                <span>{row.category.replace(/_/g, " ")}</span><strong>{money(row.amount)}</strong></li>
              ))}</ul>}
          </section>
          <section className="ss-card ss-ops-card">
            <h2>Product profitability</h2>
            {analytics?.products.length === 0
              ? <p className="ss-muted">No product sales were recorded for this period.</p>
              : <div className="ss-table-wrap"><table className="ss-table ss-ops-product-table">
                <thead><tr><th>Product</th><th>Units</th><th>Revenue</th><th>Cost of goods</th><th>Gross profit</th><th>Write-offs</th><th>After write-offs</th></tr></thead>
                <tbody>{analytics?.products.map((product) => (
                  <tr key={product.productId}>
                    <td><span className="ss-cell-title">{product.productName}</span><div className="ss-cell-sub">{product.sku}</div></td>
                    <td>{product.unitsSold}</td>
                    <td>{money(product.revenue)}</td>
                    <td>{money(product.costOfGoodsSold)}</td>
                    <td>{money(product.grossProfit)}</td>
                    <td>{money(product.writeOffCost)}</td>
                    <td className={product.profitAfterWriteOffs < 0 ? "is-loss" : ""}>{money(product.profitAfterWriteOffs)}<div className="ss-cell-sub">{product.result.replace(/_/g, " ")}</div></td>
                  </tr>
                ))}</tbody>
              </table></div>}
          </section>
          <p className="ss-hint">{report.basis}</p>
        </>
      )}
    </PageFrame>
  );
}

type Supplier = {
  id: number;
  name: string;
  contactPerson: string | null;
  phone: string | null;
  email: string | null;
  address: string | null;
  defaultLeadTimeDays: number;
  notes: string | null;
  active: boolean;
};

const asSupplier = (value: unknown): Supplier | null => {
  if (typeof value !== "object" || value === null) return null;
  const row = value as Partial<Supplier>;
  if (typeof row.id !== "number" || typeof row.name !== "string") return null;
  return {
    id: row.id, name: row.name, contactPerson: row.contactPerson ?? null,
    phone: row.phone ?? null, email: row.email ?? null, address: row.address ?? null,
    defaultLeadTimeDays: typeof row.defaultLeadTimeDays === "number" ? row.defaultLeadTimeDays : 1,
    notes: row.notes ?? null, active: row.active !== false,
  };
};

type SupplierPrice = {
  id: number;
  supplierId: number;
  productId: number;
  productName: string;
  sku: string;
  unitPrice: number;
  effectiveDate: string;
  note: string | null;
  recordedByName: string | null;
  recordedAt: string;
};

function isSupplierPrice(value: unknown): value is SupplierPrice {
  if (typeof value !== "object" || value === null) return false;
  const row = value as Partial<SupplierPrice>;
  return typeof row.id === "number" && typeof row.supplierId === "number"
    && typeof row.productId === "number" && typeof row.productName === "string"
    && typeof row.sku === "string" && typeof row.unitPrice === "number"
    && typeof row.effectiveDate === "string" && typeof row.recordedAt === "string";
}

function SupplierPriceManager({ storeId, supplier, currency }: {
  storeId: number; supplier: Supplier; currency: string;
}) {
  const [attempt, setAttempt] = useState(0);
  const [selectedProductId, setSelectedProductId] = useState<number | null>(null);
  const [products, setProducts] = useState<LoadState<StockRow[]>>({ status: "loading" });
  const [currentPrices, setCurrentPrices] = useState<LoadState<SupplierPrice[]>>({ status: "loading" });
  const [history, setHistory] = useState<LoadState<SupplierPrice[]>>({ status: "loading" });
  const [saving, setSaving] = useState(false);
  const [message, setMessage] = useState("");
  const [formError, setFormError] = useState("");
  const [productSearch, setProductSearch] = useState("");
  const [productQuery, setProductQuery] = useState("");

  useEffect(() => {
    const timer = window.setTimeout(() => setProductQuery(productSearch.trim()), 250);
    return () => window.clearTimeout(timer);
  }, [productSearch]);

  useEffect(() => {
    const controller = new AbortController();
    listStock(storeId, { search: productQuery, categoryId: "", lowOnly: false }, controller.signal)
      .then((rows) => {
        setProducts({ status: "ready", data: rows });
        setSelectedProductId((selected) => rows.some((row) => row.productId === selected)
          ? selected : rows[0]?.productId ?? null);
      })
      .catch((error: Error) => {
        if (error.name !== "AbortError") setProducts({ status: "error", message: error.message });
      });
    request<unknown[]>(`/api/stores/${storeId}/suppliers/${supplier.id}/prices`, { signal: controller.signal })
      .then((rows) => {
        if (!Array.isArray(rows) || rows.some((row) => !isSupplierPrice(row))) {
          throw new ApiError(200, "The server returned an invalid supplier price list.");
        }
        setCurrentPrices({ status: "ready", data: rows as SupplierPrice[] });
      })
      .catch((error: Error) => {
        if (error.name !== "AbortError") {
          setCurrentPrices({ status: "error", message: error instanceof ApiError ? error.message : "Could not load supplier prices." });
        }
      });
    return () => controller.abort();
  }, [storeId, supplier.id, attempt, productQuery]);

  useEffect(() => {
    if (selectedProductId === null) return;
    const controller = new AbortController();
    request<unknown[]>(`/api/stores/${storeId}/suppliers/${supplier.id}/products/${selectedProductId}/prices`, { signal: controller.signal })
      .then((rows) => {
        if (!Array.isArray(rows) || rows.some((row) => !isSupplierPrice(row))) {
          throw new ApiError(200, "The server returned an invalid price history.");
        }
        setHistory({ status: "ready", data: rows as SupplierPrice[] });
      })
      .catch((error: Error) => {
        if (error.name !== "AbortError") {
          setHistory({ status: "error", message: error instanceof ApiError ? error.message : "Could not load price history." });
        }
      });
    return () => controller.abort();
  }, [storeId, supplier.id, selectedProductId, attempt]);

  const savePrice = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (selectedProductId === null || saving || !supplier.active) return;
    const formElement = event.currentTarget;
    const values = new FormData(formElement);
    const unitPrice = Number(values.get("unitPrice"));
    if (!Number.isFinite(unitPrice) || unitPrice < 0 || !/^\d{1,10}(\.\d{1,2})?$/.test(String(values.get("unitPrice") ?? ""))) {
      setFormError("Enter a non-negative price with up to 2 decimal places.");
      return;
    }
    setSaving(true);
    setFormError("");
    setMessage("");
    try {
      await request(`/api/stores/${storeId}/suppliers/${supplier.id}/prices`, {
        method: "POST",
        body: {
          productId: selectedProductId,
          unitPrice,
          effectiveDate: String(values.get("effectiveDate") ?? "") || null,
          note: String(values.get("note") ?? "").trim() || null,
        },
      });
      formElement.reset();
      setMessage("Supplier price recorded. Price history is append-only.");
      setCurrentPrices({ status: "loading" });
      setHistory({ status: "loading" });
      setAttempt((value) => value + 1);
    } catch (error) {
      setFormError(error instanceof Error ? error.message : "Could not record this supplier price.");
    } finally {
      setSaving(false);
    }
  };

  const product = products.status === "ready"
    ? products.data.find((item) => item.productId === selectedProductId) ?? null
    : null;
  const currentPrice = currentPrices.status === "ready"
    ? currentPrices.data.find((item) => item.productId === selectedProductId) ?? null
    : null;
  const historyState: LoadState<SupplierPrice[]> = selectedProductId === null
    ? { status: "ready", data: [] }
    : history;
  const money = (amount: number) => currencyText(amount, currency);

  return (
    <section className="ss-card ss-ops-card ss-ops-price-manager" aria-labelledby={`supplier-prices-${supplier.id}`}>
      <header className="ss-ops-panel-head">
        <div><h2 id={`supplier-prices-${supplier.id}`}>Supplier prices · {supplier.name}</h2><p className="ss-muted">Record dated supplier quotes; existing entries cannot be edited or deleted.</p></div>
        <button className="ss-btn ss-btn--small" type="button" onClick={() => { setCurrentPrices({ status: "loading" }); setProducts({ status: "loading" }); setHistory({ status: "loading" }); setAttempt((value) => value + 1); }}>Refresh</button>
      </header>
      {products.status === "loading" && <div className="ss-state" role="status">Loading products…</div>}
      {products.status === "error" && <div className="ss-state" role="alert">{products.message}</div>}
      {products.status === "ready" && products.data.length === 0 && <div className="ss-state"><strong>No active products</strong><span>Add products before recording supplier quotes.</span></div>}
      {products.status === "ready" && products.data.length > 0 && (
        <>
          <div className="ss-ops-price-current">
            <div className="ss-field">
              <label htmlFor={`supplier-product-search-${supplier.id}`}>Find a product</label>
              <input id={`supplier-product-search-${supplier.id}`} className="ss-input" type="search" value={productSearch} onChange={(event) => setProductSearch(event.target.value)} placeholder="Search name or SKU" />
            </div>
            <div className="ss-field">
              <label htmlFor={`supplier-product-${supplier.id}`}>Product</label>
              <select id={`supplier-product-${supplier.id}`} className="ss-input" value={selectedProductId ?? ""} onChange={(event) => { setHistory({ status: "loading" }); setSelectedProductId(Number(event.target.value)); }}>
                {products.data.map((item) => <option key={item.productId} value={item.productId}>{item.name} · {item.sku}</option>)}
              </select>
            </div>
            {product && <div><span className="ss-cell-sub">Current stock</span><strong>{product.currentStock} {product.unit}</strong></div>}
            <div><span className="ss-cell-sub">Current supplier quote</span><strong>{currentPrices.status === "ready" ? currentPrice ? `${money(currentPrice.unitPrice)} · ${currentPrice.effectiveDate}` : "No active quote" : currentPrices.status === "error" ? "Unavailable" : "Loading…"}</strong></div>
          </div>
          {currentPrices.status === "error" && <p className="ss-error-text" role="alert">{currentPrices.message}</p>}
          {supplier.active && (
            <form className="ss-ops-price-form" onSubmit={(event) => void savePrice(event)}>
              <div className="ss-field"><label htmlFor={`supplier-price-${supplier.id}`}>Quoted unit price</label><input id={`supplier-price-${supplier.id}`} name="unitPrice" className="ss-input" type="number" min="0" max="9999999999.99" step="0.01" required /></div>
              <div className="ss-field"><label htmlFor={`supplier-price-date-${supplier.id}`}>Effective date</label><input id={`supplier-price-date-${supplier.id}`} name="effectiveDate" className="ss-input" type="date" /></div>
              <div className="ss-field"><label htmlFor={`supplier-price-note-${supplier.id}`}>Note</label><input id={`supplier-price-note-${supplier.id}`} name="note" className="ss-input" maxLength={255} /></div>
              <button className="ss-btn ss-btn--primary" type="submit" disabled={saving || selectedProductId === null}>{saving ? "Recording…" : "Record quote"}</button>
            </form>
          )}
          {message && <p className="ss-banner ss-banner--ok" role="status">{message}</p>}
          {formError && <p className="ss-error-text" role="alert">{formError}</p>}
          <h3 className="ss-ops-subtitle">Price history for selected product</h3>
          <LoadMessage state={historyState} retry={() => { setHistory({ status: "loading" }); setAttempt((value) => value + 1); }} />
          {historyState.status === "ready" && (historyState.data.length === 0
            ? <p className="ss-muted">No quotes have been recorded for this product.</p>
            : <div className="ss-table-wrap"><table className="ss-table">
              <thead><tr><th>Effective date</th><th>Quoted price</th><th>Note</th><th>Recorded by</th><th>Entered</th></tr></thead>
              <tbody>{historyState.data.map((price) => (
                <tr key={price.id}><td>{price.effectiveDate}</td><td>{money(price.unitPrice)}</td><td>{price.note || "–"}</td><td>{price.recordedByName || "–"}</td><td>{price.recordedAt.slice(0, 10)}</td></tr>
              ))}</tbody>
            </table></div>)}
          {!supplier.active && <p className="ss-hint">This supplier is inactive. Existing quotes remain visible, but new prices cannot be recorded.</p>}
        </>
      )}
    </section>
  );
}

export function SuppliersPage() {
  const { storeId, currency = "INR" } = useStoreContext();
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<LoadState<Supplier[]>>({ status: "loading" });
  const [showInactive, setShowInactive] = useState(false);
  const [priceSupplierId, setPriceSupplierId] = useState<number | null>(null);
  const [saving, setSaving] = useState(false);
  const [deactivatingId, setDeactivatingId] = useState<number | null>(null);
  const [message, setMessage] = useState("");
  const [formError, setFormError] = useState("");

  useEffect(() => {
    if (storeId === null) return;
    const controller = new AbortController();
    const query = new URLSearchParams({ includeInactive: String(showInactive) });
    request<unknown>(`/api/stores/${storeId}/suppliers?${query}`, { signal: controller.signal })
      .then((response) => {
        if (!Array.isArray(response)) throw new ApiError(200, "The server returned an unexpected supplier list.");
        const suppliers = response.map(asSupplier);
        if (suppliers.some((supplier) => supplier === null)) {
          throw new ApiError(200, "The server returned a supplier with invalid fields.");
        }
        setState({ status: "ready", data: suppliers as Supplier[] });
      })
      .catch((error: Error) => {
        if (error.name !== "AbortError") {
          setState({ status: "error", message: error instanceof ApiError ? error.message : "Something went wrong." });
        }
      });
    return () => controller.abort();
  }, [storeId, showInactive, attempt]);

  const create = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (storeId === null || saving) return;
    const formElement = event.currentTarget;
    const form = new FormData(formElement);
    const name = String(form.get("name") ?? "").trim();
    if (!name) {
      setFormError("Supplier name is required.");
      return;
    }
    const optional = (key: string) => String(form.get(key) ?? "").trim() || null;
    setSaving(true);
    setFormError("");
    setMessage("");
    try {
      await request(`/api/stores/${storeId}/suppliers`, {
        method: "POST",
        body: {
          name,
          contactPerson: optional("contactPerson"),
          phone: optional("phone"),
          email: optional("email"),
          address: optional("address"),
          defaultLeadTimeDays: Number(form.get("leadTime") || 1),
          notes: optional("notes"),
        },
      });
      formElement.reset();
      setMessage(`Added supplier ${name}.`);
      setState({ status: "loading" });
      setAttempt((value) => value + 1);
    } catch (error) {
      setFormError(error instanceof Error ? error.message : "Could not save this supplier.");
    } finally {
      setSaving(false);
    }
  };

  const deactivate = async (supplier: Supplier) => {
    if (storeId === null || deactivatingId !== null) return;
    if (!window.confirm(`Deactivate ${supplier.name}? Existing purchase history will be kept.`)) return;
    setDeactivatingId(supplier.id);
    setFormError("");
    setMessage("");
    try {
      await request(`/api/stores/${storeId}/suppliers/${supplier.id}/deactivate`, { method: "POST" });
      setMessage(`Deactivated ${supplier.name}.`);
      setState({ status: "loading" });
      setAttempt((value) => value + 1);
    } catch (error) {
      setFormError(error instanceof Error ? error.message : "Could not deactivate this supplier.");
    } finally {
      setDeactivatingId(null);
    }
  };

  return (
    <PageFrame title="Suppliers" subtitle="Manage supplier contacts and delivery lead times for this store.">
      {storeId === null && <div className="ss-state" role="alert">Select a store to manage suppliers.</div>}
      {storeId !== null && (
        <>
          {message && <p className="ss-banner ss-banner--ok" role="status">{message}</p>}
          <form className="ss-card ss-ops-form" onSubmit={create}>
            <h2>Add supplier</h2>
            <div className="ss-grid">
              <Field name="name" label="Supplier name" required />
              <Field name="contactPerson" label="Contact person" />
              <Field name="phone" label="Phone" />
              <Field name="email" label="Email" type="email" />
              <Field name="leadTime" label="Default lead time (days)" type="number" min="0" max="365" defaultValue="1" />
              <Field name="address" label="Address" />
              <Field name="notes" label="Notes" />
            </div>
            {formError && <p className="ss-error-text" role="alert">{formError}</p>}
            <div><button className="ss-btn ss-btn--primary" type="submit" disabled={saving}>{saving ? "Saving…" : "Add supplier"}</button></div>
          </form>
          <div className="ss-toolbar">
            <label className="ss-check"><input type="checkbox" checked={showInactive} onChange={(event) => { setState({ status: "loading" }); setShowInactive(event.target.checked); }} /> Include inactive suppliers</label>
          </div>
          <LoadMessage state={state} retry={() => { setState({ status: "loading" }); setAttempt((value) => value + 1); }} />
          {state.status === "ready" && (
            <section className="ss-card">
              {state.data.length === 0 ? (
                <div className="ss-state"><strong>No suppliers yet</strong><span>Add a supplier above to connect purchasing records.</span></div>
              ) : (
                <div className="ss-table-wrap">
                  <table className="ss-table">
                    <thead><tr><th>Supplier</th><th>Contact</th><th>Lead time</th><th>Status</th><th>Actions</th></tr></thead>
                    <tbody>{state.data.map((supplier) => (
                      <tr key={supplier.id}>
                        <td><span className="ss-cell-title">{supplier.name}</span>{supplier.address && <div className="ss-cell-sub">{supplier.address}</div>}</td>
                        <td>{supplier.contactPerson || "–"}<div className="ss-cell-sub">{supplier.email || supplier.phone || "No contact details"}</div></td>
                        <td>{supplier.defaultLeadTimeDays} days</td>
                        <td><span className={`ss-badge ${supplier.active ? "ss-badge--ok" : "ss-badge--low"}`}>{supplier.active ? "Active" : "Inactive"}</span></td>
                        <td className="ss-ops-actions">
                          <button className="ss-btn ss-btn--small" type="button" aria-expanded={priceSupplierId === supplier.id} onClick={() => setPriceSupplierId((id) => id === supplier.id ? null : supplier.id)}>{priceSupplierId === supplier.id ? "Hide prices" : "Prices"}</button>
                          {supplier.active && <button className="ss-btn ss-btn--small ss-btn--danger-ghost" type="button" disabled={deactivatingId !== null} onClick={() => void deactivate(supplier)}>{deactivatingId === supplier.id ? "Deactivating…" : "Deactivate"}</button>}
                        </td>
                      </tr>
                    ))}</tbody>
                  </table>
                </div>
              )}
            </section>
          )}
          {priceSupplierId !== null && state.status === "ready" && (() => {
            const selectedSupplier = state.data.find((supplier) => supplier.id === priceSupplierId);
            return selectedSupplier ? <SupplierPriceManager key={selectedSupplier.id} storeId={storeId} supplier={selectedSupplier} currency={currency} /> : null;
          })()}
        </>
      )}
    </PageFrame>
  );
}

function Field({ name, label, type = "text", required = false, ...props }: {
  name: string; label: string; type?: string; required?: boolean;
  min?: string; max?: string; step?: string; defaultValue?: string;
}) {
  return <div className="ss-field"><label htmlFor={`supplier-${name}`}>{label}</label><input className="ss-input" id={`supplier-${name}`} name={name} type={type} required={required} {...props} /></div>;
}

export function MarketIntelligencePage() {
  const { storeId, role, currency = "INR" } = useStoreContext();
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<LoadState<{ productId: number; productName: string; sku: string; quotes: { supplierId: number; supplierName: string; unitPrice: number; effectiveDate: string }[] }[]>>({ status: "loading" });

  useEffect(() => {
    if (storeId === null || (role !== "OWNER" && role !== "MANAGER")) return;
    const controller = new AbortController();
    const load = async () => {
      const rawSuppliers = await request<unknown>(`/api/stores/${storeId}/suppliers`, { signal: controller.signal });
      if (!Array.isArray(rawSuppliers)) throw new ApiError(200, "The server returned an invalid supplier list.");
      const suppliers = rawSuppliers.map(asSupplier);
      if (suppliers.some((supplier) => supplier === null)) throw new ApiError(200, "The server returned an invalid supplier.");
      const activeSuppliers = (suppliers as Supplier[]).filter((supplier) => supplier.active);
      const quoteLists = await Promise.all(activeSuppliers.map(async (supplier) => {
        const rows = await request<unknown>(`/api/stores/${storeId}/suppliers/${supplier.id}/prices`, { signal: controller.signal });
        if (!Array.isArray(rows) || rows.some((row) => !isSupplierPrice(row))) {
          throw new ApiError(200, `The server returned invalid prices for ${supplier.name}.`);
        }
        return { supplier, prices: rows as SupplierPrice[] };
      }));
      const grouped = new Map<number, { productId: number; productName: string; sku: string; quotes: { supplierId: number; supplierName: string; unitPrice: number; effectiveDate: string }[] }>();
      for (const { supplier, prices } of quoteLists) {
        for (const price of prices) {
          const entry = grouped.get(price.productId) ?? {
            productId: price.productId,
            productName: price.productName,
            sku: price.sku,
            quotes: [],
          };
          entry.quotes.push({
            supplierId: supplier.id,
            supplierName: supplier.name,
            unitPrice: price.unitPrice,
            effectiveDate: price.effectiveDate,
          });
          grouped.set(price.productId, entry);
        }
      }
      return [...grouped.values()].sort((a, b) => a.productName.localeCompare(b.productName));
    };
    load()
      .then((quotes) => setState({ status: "ready", data: quotes }))
      .catch((error: Error) => {
        if (error.name !== "AbortError") {
          setState({ status: "error", message: error instanceof ApiError ? error.message : "Could not load supplier price comparisons." });
        }
      });
    return () => controller.abort();
  }, [storeId, role, attempt]);

  if (role !== "OWNER" && role !== "MANAGER") {
    return (
      <PageFrame title="Market intelligence" subtitle="Compare current supplier quotes recorded by your store.">
        <div className="ss-state" role="alert">Supplier price comparisons are available to owners and managers.</div>
      </PageFrame>
    );
  }

  return (
    <PageFrame title="Market intelligence" subtitle="Compare actual current quotes recorded from your suppliers.">
      {storeId === null && <div className="ss-state" role="alert">Select a store to compare supplier prices.</div>}
      {storeId !== null && <LoadMessage state={state} retry={() => { setState({ status: "loading" }); setAttempt((value) => value + 1); }} />}
      {state.status === "ready" && state.data.length === 0 && (
        <div className="ss-ops-notice">
          <strong>No current supplier quotes yet</strong>
          <p>Record supplier prices on the Suppliers screen. Comparisons here use only your store’s actual quotes and do not represent external market or competitor prices.</p>
        </div>
      )}
      {state.status === "ready" && state.data.length > 0 && (
        <section className="ss-card">
          <div className="ss-table-wrap"><table className="ss-table ss-ops-market-table">
            <thead><tr><th>Product</th><th>Lowest recorded quote</th><th>Supplier quotes in force</th></tr></thead>
            <tbody>{state.data.map((item) => {
              const quotes = [...item.quotes].sort((a, b) => a.unitPrice - b.unitPrice);
              return <tr key={item.productId}>
                <td><span className="ss-cell-title">{item.productName}</span><div className="ss-cell-sub">{item.sku}</div></td>
                <td><strong>{currencyText(quotes[0].unitPrice, currency)}</strong><div className="ss-cell-sub">{quotes[0].supplierName} · {quotes[0].effectiveDate}</div></td>
                <td><div className="ss-ops-quote-list">{quotes.map((quote) => <span key={quote.supplierId}>{quote.supplierName}: <strong>{currencyText(quote.unitPrice, currency)}</strong><small> from {quote.effectiveDate}</small></span>)}</div></td>
              </tr>;
            })}</tbody>
          </table></div>
        </section>
      )}
      <p className="ss-hint">These are store-recorded supplier quotes, not external market prices or competitor data. Future-dated prices are excluded until effective.</p>
    </PageFrame>
  );
}

export function SettingsPage() {
  const { storeId, role, currency, onStoreUpdated } = useStoreContext();
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<LoadState<StoreSettings>>({ status: "loading" });
  const [saving, setSaving] = useState(false);
  const [message, setMessage] = useState("");
  const [formError, setFormError] = useState("");

  useEffect(() => {
    if (storeId === null || role !== "OWNER") return;
    const controller = new AbortController();
    getStoreSettings(storeId, controller.signal)
      .then((settings) => setState({ status: "ready", data: settings }))
      .catch((error: Error) => {
        if (error.name !== "AbortError") {
          setState({ status: "error", message: error instanceof ApiError ? error.message : "Could not load store settings." });
        }
      });
    return () => controller.abort();
  }, [storeId, role, attempt]);

  const saveSettings = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (storeId === null || saving || state.status !== "ready") return;
    const values = new FormData(event.currentTarget);
    const optionalText = (key: string) => String(values.get(key) ?? "").trim() || null;
    const numeric = (key: string) => {
      const value = String(values.get(key) ?? "").trim();
      return value ? Number(value) : null;
    };
    const input: StoreSettingsInput = {
      name: String(values.get("name") ?? "").trim(),
      addressLine: optionalText("addressLine"),
      city: optionalText("city"),
      district: optionalText("district"),
      state: optionalText("state"),
      postalCode: optionalText("postalCode"),
      country: String(values.get("country") ?? "").trim(),
      latitude: numeric("latitude"),
      longitude: numeric("longitude"),
      timezone: String(values.get("timezone") ?? "").trim(),
      currency: String(values.get("currency") ?? "").trim().toUpperCase(),
      taxRatePercent: numeric("taxRatePercent") ?? 0,
    };
    if (!Number.isFinite(input.taxRatePercent) || input.taxRatePercent < 0 || input.taxRatePercent > 100) {
      setFormError("Tax rate must be between 0 and 100 percent.");
      return;
    }
    if ((input.latitude === null) !== (input.longitude === null)) {
      setFormError("Enter both latitude and longitude, or leave both blank.");
      return;
    }
    setSaving(true);
    setFormError("");
    setMessage("");
    try {
      const updated = await updateStoreSettings(storeId, input);
      setState({ status: "ready", data: updated });
      onStoreUpdated?.({ name: updated.name, currency: updated.currency });
      setMessage("Store settings saved.");
    } catch (error) {
      setFormError(error instanceof Error ? error.message : "Could not save store settings.");
    } finally {
      setSaving(false);
    }
  };

  return (
    <PageFrame title="Settings" subtitle="Manage your store identity, location, currency and invoice tax rate.">
      {storeId === null && <div className="ss-state" role="alert">Select a store to view its settings.</div>}
      {storeId !== null && role !== "OWNER" && <div className="ss-state" role="alert">Only the store owner can change these settings.</div>}
      {storeId !== null && role === "OWNER" && (
        <>
          <LoadMessage state={state} retry={() => { setState({ status: "loading" }); setAttempt((value) => value + 1); }} />
          {message && <p className="ss-banner ss-banner--ok" role="status">{message}</p>}
          {state.status === "ready" && (
            <form key={`${state.data.id}-${attempt}`} className="ss-card ss-ops-form" onSubmit={(event) => void saveSettings(event)}>
              <h2>Store profile</h2>
              <dl className="ss-ops-ledger ss-ops-store-meta"><dt>Store ID</dt><dd>{state.data.id}</dd><dt>Your role</dt><dd>{role}</dd><dt>Current app currency</dt><dd>{currency ?? state.data.currency}</dd></dl>
              <div className="ss-grid">
                <Field name="name" label="Store name" required defaultValue={state.data.name} />
                <Field name="country" label="Country" required defaultValue={state.data.country} />
                <Field name="addressLine" label="Street address" defaultValue={state.data.addressLine ?? ""} />
                <Field name="city" label="City" defaultValue={state.data.city ?? ""} />
                <Field name="district" label="District" defaultValue={state.data.district ?? ""} />
                <Field name="state" label="State / region" defaultValue={state.data.state ?? ""} />
                <Field name="postalCode" label="Postal code" defaultValue={state.data.postalCode ?? ""} />
                <Field name="timezone" label="IANA time zone" required defaultValue={state.data.timezone} />
                <Field name="currency" label="ISO 4217 currency code" required min="3" max="3" defaultValue={state.data.currency} />
                <Field name="taxRatePercent" label="Invoice tax rate (%)" type="number" min="0" max="100" step="0.01" required defaultValue={String(state.data.taxRatePercent)} />
                <Field name="latitude" label="Latitude (optional)" type="number" min="-90" max="90" step="0.000001" defaultValue={state.data.latitude === null ? "" : String(state.data.latitude)} />
                <Field name="longitude" label="Longitude (optional)" type="number" min="-180" max="180" step="0.000001" defaultValue={state.data.longitude === null ? "" : String(state.data.longitude)} />
              </div>
              <p className="ss-hint">Tax changes apply to new invoices only. Use a valid IANA time zone (for example, Asia/Kolkata) and ISO currency code (for example, INR).</p>
              {formError && <p className="ss-error-text" role="alert">{formError}</p>}
              <div><button className="ss-btn ss-btn--primary" type="submit" disabled={saving}>{saving ? "Saving…" : "Save store settings"}</button></div>
            </form>
          )}
        </>
      )}
    </PageFrame>
  );
}

export function AiPredictionsPage() {
  const { storeId, role } = useStoreContext();
  const [productSearch, setProductSearch] = useState("");
  const [productQuery, setProductQuery] = useState("");
  const [products, setProducts] = useState<LoadState<StockRow[]>>({ status: "loading" });
  const [productAttempt, setProductAttempt] = useState(0);
  const [productId, setProductId] = useState<number | null>(null);
  const [horizonDays, setHorizonDays] = useState(30);
  const [attempt, setAttempt] = useState(0);
  const [forecast, setForecast] = useState<LoadState<ForecastResult>>({ status: "loading" });

  useEffect(() => {
    const timer = window.setTimeout(() => setProductQuery(productSearch.trim()), 250);
    return () => window.clearTimeout(timer);
  }, [productSearch]);

  useEffect(() => {
    if (storeId === null || (role !== "OWNER" && role !== "MANAGER")) return;
    const controller = new AbortController();
    listStock(storeId, { search: productQuery, categoryId: "", lowOnly: false }, controller.signal)
      .then((rows) => {
        setProducts({ status: "ready", data: rows });
        setProductId((selected) => rows.some((row) => row.productId === selected) ? selected : rows[0]?.productId ?? null);
      })
      .catch((error: Error) => {
        if (error.name !== "AbortError") setProducts({ status: "error", message: error.message });
      });
    return () => controller.abort();
  }, [storeId, role, productQuery, productAttempt]);

  useEffect(() => {
    if (storeId === null || productId === null || (role !== "OWNER" && role !== "MANAGER")) return;
    const controller = new AbortController();
    request<unknown>(`/api/stores/${storeId}/products/${productId}/forecast?horizonDays=${horizonDays}`, { signal: controller.signal })
      .then((value) => {
        if (!isForecastResult(value)) throw new ApiError(200, "The server returned an invalid forecast.");
        setForecast({ status: "ready", data: value });
      })
      .catch((error: Error) => {
        if (error.name !== "AbortError") {
          setForecast({ status: "error", message: error instanceof ApiError ? error.message : "Could not load a demand forecast." });
        }
      });
    return () => controller.abort();
  }, [storeId, role, productId, horizonDays, attempt]);

  if (role !== "OWNER" && role !== "MANAGER") {
    return (
      <PageFrame title="Demand predictions" subtitle="Forecasting requires owner or manager access.">
        <div className="ss-state" role="alert">This section is available to owners and managers only.</div>
      </PageFrame>
    );
  }

  const selectedProduct = products.status === "ready"
    ? products.data.find((item) => item.productId === productId) ?? null
    : null;
  return (
    <PageFrame title="Demand predictions" subtitle="Models are selected using chronological validation against this store’s recorded sales.">
      {storeId === null && <div className="ss-state" role="alert">Select a store to generate demand predictions.</div>}
      {storeId !== null && (
        <>
          <div className="ss-toolbar ss-ops-forecast-controls">
            <div className="ss-field"><label htmlFor="forecast-search">Find product</label><input id="forecast-search" className="ss-input" type="search" value={productSearch} onChange={(event) => setProductSearch(event.target.value)} placeholder="Search name or SKU" /></div>
            <div className="ss-field"><label htmlFor="forecast-product">Product</label><select id="forecast-product" className="ss-input" value={productId ?? ""} onChange={(event) => { setForecast({ status: "loading" }); setProductId(Number(event.target.value)); }} disabled={products.status !== "ready" || products.data.length === 0}>
              {products.status === "ready" && products.data.map((item) => <option key={item.productId} value={item.productId}>{item.name} · {item.sku}</option>)}
            </select></div>
            <div className="ss-field"><label htmlFor="forecast-horizon">Forecast horizon</label><select id="forecast-horizon" className="ss-input" value={horizonDays} onChange={(event) => { setForecast({ status: "loading" }); setHorizonDays(Number(event.target.value)); }}>
              {[7, 14, 30].map((days) => <option key={days} value={days}>{days} days</option>)}
            </select></div>
          </div>
          <LoadMessage state={products} retry={() => { setProducts({ status: "loading" }); setProductAttempt((value) => value + 1); }} />
          {products.status === "ready" && products.data.length === 0 && (
            <div className="ss-state"><strong>No matching active products</strong><span>Record sales for an active product before requesting a forecast.</span></div>
          )}
          {selectedProduct && (
            <>
              <p className="ss-ops-selected-product"><strong>{selectedProduct.name}</strong> · {selectedProduct.currentStock} {selectedProduct.unit} in stock</p>
              <LoadMessage state={forecast} retry={() => { setForecast({ status: "loading" }); setAttempt((value) => value + 1); }} />
              {forecast.status === "ready" && <ForecastResultView forecast={forecast.data} />}
            </>
          )}
        </>
      )}
    </PageFrame>
  );
}

type ForecastResult = {
  status: "ok" | "limited" | "insufficient_data";
  confidence: "none" | "low" | "medium" | "high";
  history_days: number;
  zero_filled_days: number;
  last_history_date: string;
  selected_model: string | null;
  validation_horizon_days: number;
  horizons: { horizon_days: number; expected_total: number; lower_80: number; upper_80: number }[];
  daily: { date: string; expected: number; lower_80: number; upper_80: number }[];
  evaluation: { model: string; label: string; status: string; reason: string | null; folds: number | null; mae: number | null; rmse: number | null; wape: number | null }[];
  warnings: string[];
};

function isForecastResult(value: unknown): value is ForecastResult {
  if (typeof value !== "object" || value === null) return false;
  const result = value as Partial<ForecastResult>;
  return (result.status === "ok" || result.status === "limited" || result.status === "insufficient_data")
    && (result.confidence === "none" || result.confidence === "low" || result.confidence === "medium" || result.confidence === "high")
    && typeof result.history_days === "number" && typeof result.zero_filled_days === "number"
    && typeof result.last_history_date === "string" && typeof result.validation_horizon_days === "number"
    && (result.selected_model === null || typeof result.selected_model === "string")
    && Array.isArray(result.horizons) && Array.isArray(result.daily)
    && Array.isArray(result.evaluation) && Array.isArray(result.warnings);
}

function ForecastResultView({ forecast }: { forecast: ForecastResult }) {
  const horizon = forecast.horizons[0];
  return (
    <div className="ss-ops-forecast-results">
      {horizon && <div className="ss-ops-stats ss-ops-stats--finance">
        <Stat label={`Expected units · ${horizon.horizon_days} days`} value={horizon.expected_total} />
        <Stat label="Approximate lower bound" value={horizon.lower_80} />
        <Stat label="Approximate upper bound" value={horizon.upper_80} />
      </div>}
      <section className="ss-card ss-ops-card">
        <h2>Forecast method and data</h2>
        <dl className="ss-ops-ledger">
          <dt>Status</dt><dd>{forecast.status.replace(/_/g, " ")}</dd>
          <dt>Confidence</dt><dd>{forecast.confidence}</dd>
          <dt>Selected method</dt><dd>{forecast.selected_model ?? "No model selected"}</dd>
          <dt>Sales history</dt><dd>{forecast.history_days} days through {forecast.last_history_date}</dd>
          <dt>Days treated as zero sales</dt><dd>{forecast.zero_filled_days}</dd>
          <dt>Validation method</dt><dd>Rolling {forecast.validation_horizon_days}-day backtest</dd>
        </dl>
      </section>
      {forecast.daily.length > 0 && <section className="ss-card ss-ops-card">
        <h2>Daily forecast</h2>
        <div className="ss-table-wrap"><table className="ss-table ss-ops-forecast-table">
          <thead><tr><th>Date</th><th>Expected units</th><th>Approx. lower</th><th>Approx. upper</th></tr></thead>
          <tbody>{forecast.daily.map((day) => <tr key={day.date}><td>{day.date}</td><td>{day.expected}</td><td>{day.lower_80}</td><td>{day.upper_80}</td></tr>)}</tbody>
        </table></div>
      </section>}
      <section className="ss-card ss-ops-card">
        <h2>Model validation results</h2>
        <div className="ss-table-wrap"><table className="ss-table ss-ops-validation-table">
          <thead><tr><th>Method</th><th>Status</th><th>Folds</th><th>MAE</th><th>RMSE</th><th>WAPE</th></tr></thead>
          <tbody>{forecast.evaluation.map((item) => <tr key={item.model}><td>{item.label}</td><td>{item.reason ?? item.status}</td><td>{item.folds ?? "–"}</td><td>{item.mae ?? "–"}</td><td>{item.rmse ?? "–"}</td><td>{item.wape === null ? "–" : `${(item.wape * 100).toFixed(1)}%`}</td></tr>)}</tbody>
        </table></div>
      </section>
      <p className="ss-hint">Bounds are approximate and must not be treated as guarantees. Demand forecasts use past sales only; seasonality, promotions, weather, censored demand and supplier disruptions are not incorporated.</p>
      {forecast.warnings.map((warning) => <p key={warning} className="ss-banner ss-banner--warn">{warning}</p>)}
    </div>
  );
}
