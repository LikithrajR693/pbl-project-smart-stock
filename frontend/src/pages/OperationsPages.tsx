import { useEffect, useState, type FormEvent, type ReactNode } from "react";
import { Link } from "react-router-dom";
import { ApiError, request, useStoreContext } from "../api/stockApi";
import { fetchDashboard, type AlertItem, type Dashboard } from "../api/dashboardApi";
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

export function SuppliersPage() {
  const { storeId } = useStoreContext();
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<LoadState<Supplier[]>>({ status: "loading" });
  const [showInactive, setShowInactive] = useState(false);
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
                        <td>{supplier.active && <button className="ss-btn ss-btn--small ss-btn--danger-ghost" type="button" disabled={deactivatingId !== null} onClick={() => void deactivate(supplier)}>{deactivatingId === supplier.id ? "Deactivating…" : "Deactivate"}</button>}</td>
                      </tr>
                    ))}</tbody>
                  </table>
                </div>
              )}
            </section>
          )}
        </>
      )}
    </PageFrame>
  );
}

function Field({ name, label, type = "text", required = false, ...props }: {
  name: string; label: string; type?: string; required?: boolean;
  min?: string; max?: string; defaultValue?: string;
}) {
  return <div className="ss-field"><label htmlFor={`supplier-${name}`}>{label}</label><input className="ss-input" id={`supplier-${name}`} name={name} type={type} required={required} {...props} /></div>;
}

export function MarketIntelligencePage() {
  return (
    <PageFrame title="Market intelligence" subtitle="External price comparisons require a configured source.">
      <div className="ss-ops-notice">
        <strong>No market-price provider is connected</strong>
          <p>SmartStock currently has no external market-price feed. It will not display or estimate competitor prices. Supplier price history is supported by the backend but is not yet available through this screen.</p>
      </div>
    </PageFrame>
  );
}

export function SettingsPage() {
  const { storeId, role, currency } = useStoreContext();
  return (
    <PageFrame title="Settings" subtitle="Current store and access information.">
      <section className="ss-card ss-ops-card">
        <h2>Store context</h2>
        <dl className="ss-ops-ledger">
          <dt>Store ID</dt><dd>{storeId ?? "–"}</dd>
          <dt>Currency</dt><dd>{currency ?? "–"}</dd>
          <dt>Your store role</dt><dd>{role ?? "–"}</dd>
        </dl>
        <p className="ss-hint">Store editing, staff management, and tax configuration are not available in this version. Registration supplies the initial store details.</p>
      </section>
    </PageFrame>
  );
}

export function AiPredictionsPage() {
  return (
    <PageFrame title="AI predictions" subtitle="Demand estimates are rule-based; no machine-learning model is connected.">
      <div className="ss-ops-notice">
        <strong>SmartStock does not currently generate AI predictions</strong>
        <p>The available procurement recommendations use recent confirmed sales, current stock and minimum levels. They are transparent estimates, not an AI forecast.</p>
        <Link className="ss-btn ss-btn--primary ss-ops-link" to="/procurement">View procurement recommendations</Link>
      </div>
    </PageFrame>
  );
}
