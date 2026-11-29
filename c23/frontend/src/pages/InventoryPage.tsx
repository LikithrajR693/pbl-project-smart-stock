import { useEffect, useMemo, useState, type FormEvent } from "react";
import { Link, useSearchParams } from "react-router-dom";
import {
  ApiError,
  STATUS_LABEL,
  adjustStock,
  decreaseStock,
  formatQty,
  increaseStock,
  listMovements,
  listStock,
  recordOpeningStock,
  useStoreContext,
  writeOffStock,
  type MovementType,
  type StockMovement,
  type StockRow,
} from "../api/stockApi";
import "./pages.css";

type StockAction = "OPENING_STOCK" | "INCREASE" | "DECREASE" | "WRITE_OFF" | "ADJUST";
type WriteOffType = "DAMAGE" | "EXPIRED";

interface ActionForm {
  action: StockAction;
  productId: number;
}

interface FormValues {
  quantity: string;
  countedQuantity: string;
  unitCost: string;
  reason: string;
  batchCode: string;
  manufacturedDate: string;
  expiryDate: string;
  writeOffType: WriteOffType;
}

const EMPTY_FORM: FormValues = {
  quantity: "",
  countedQuantity: "",
  unitCost: "",
  reason: "",
  batchCode: "",
  manufacturedDate: "",
  expiryDate: "",
  writeOffType: "DAMAGE",
};

const MOVEMENT_TYPES: { value: MovementType; label: string }[] = [
  { value: "OPENING_STOCK", label: "Opening stock" },
  { value: "PURCHASE_RECEIPT", label: "Purchase receipt" },
  { value: "SALE", label: "Sale" },
  { value: "SALE_CANCELLATION", label: "Sale cancellation" },
  { value: "SALES_RETURN", label: "Sales return" },
  { value: "ADJUSTMENT_IN", label: "Adjustment in" },
  { value: "ADJUSTMENT_OUT", label: "Adjustment out" },
  { value: "DAMAGE", label: "Damaged" },
  { value: "EXPIRED", label: "Expired" },
];

const DECIMAL_QUANTITY = /^\d{1,11}(\.\d{1,3})?$/;
const DECIMAL_COST = /^\d{1,10}(\.\d{1,2})?$/;

function isValidProductId(value: string | null): number | null {
  if (!value || !/^\d+$/.test(value)) return null;
  const parsed = Number(value);
  return Number.isSafeInteger(parsed) && parsed > 0 ? parsed : null;
}

function movementLabel(type: MovementType): string {
  return MOVEMENT_TYPES.find((option) => option.value === type)?.label ?? type.replaceAll("_", " ");
}

function movementTime(value: string): string {
  const parsed = new Date(value);
  return Number.isNaN(parsed.getTime()) ? value : parsed.toLocaleString("en-IN");
}

function validateForm(action: StockAction, values: FormValues): Record<string, string> {
  const errors: Record<string, string> = {};
  const quantityValue = action === "ADJUST" ? values.countedQuantity : values.quantity;
  const countCanBeZero = action === "ADJUST";
  if (!DECIMAL_QUANTITY.test(quantityValue) || (!countCanBeZero && Number(quantityValue) <= 0)) {
    errors.quantity = countCanBeZero
      ? "Enter the physical count (0 or more, up to 3 decimals)."
      : "Enter a quantity greater than 0, up to 3 decimals.";
  }
  if (action === "OPENING_STOCK" && !DECIMAL_COST.test(values.unitCost)) {
    errors.unitCost = "Enter a unit cost (0 or more, up to 2 decimals).";
  } else if (values.unitCost && !DECIMAL_COST.test(values.unitCost)) {
    errors.unitCost = "Enter a unit cost (0 or more, up to 2 decimals).";
  }
  if (action !== "OPENING_STOCK" && !values.reason.trim()) {
    errors.reason = "Enter a reason for this stock change.";
  } else if (values.reason.trim().length > 255) {
    errors.reason = "Reason must be 255 characters or fewer.";
  }
  if (values.batchCode.trim().length > 64) {
    errors.batchCode = "Batch code must be 64 characters or fewer.";
  }
  if (values.manufacturedDate && values.expiryDate && values.expiryDate < values.manufacturedDate) {
    errors.expiryDate = "Expiry date must be on or after the manufacturing date.";
  }
  return errors;
}

function actionTitle(action: StockAction): string {
  switch (action) {
    case "OPENING_STOCK": return "Record opening stock";
    case "INCREASE": return "Increase stock";
    case "DECREASE": return "Decrease stock";
    case "WRITE_OFF": return "Write off stock";
    case "ADJUST": return "Adjust to physical count";
  }
}

function ActionFormPanel({
  action,
  product,
  onCancel,
  onSaved,
}: {
  action: StockAction;
  product: StockRow;
  onCancel: () => void;
  onSaved: (message: string) => void;
}) {
  const { storeId } = useStoreContext();
  const [values, setValues] = useState<FormValues>(EMPTY_FORM);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [serverError, setServerError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  const set = (key: keyof FormValues, value: string) => {
    setValues((current) => ({ ...current, [key]: value }));
    setErrors((current) => current[key] ? { ...current, [key]: "" } : current);
  };

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (saving || storeId === null) return;
    const formErrors = validateForm(action, values);
    setErrors(formErrors);
    setServerError(null);
    if (Object.keys(formErrors).length) return;
    setSaving(true);
    const reason = values.reason.trim();
    const quantity = Number(values.quantity);
    const countedQuantity = Number(values.countedQuantity);
    const unitCost = values.unitCost ? Number(values.unitCost) : undefined;
    const dates = {
      ...(values.batchCode.trim() ? { batchCode: values.batchCode.trim() } : {}),
      ...(values.manufacturedDate ? { manufacturedDate: values.manufacturedDate } : {}),
      ...(values.expiryDate ? { expiryDate: values.expiryDate } : {}),
    };

    try {
      let result;
      switch (action) {
        case "OPENING_STOCK":
          result = await recordOpeningStock(storeId, {
              productId: product.productId, quantity, unitCost: Number(values.unitCost), ...dates,
          });
          break;
        case "INCREASE":
          result = await increaseStock(storeId, {
            productId: product.productId, quantity, unitCost, ...dates, reason,
          });
          break;
        case "DECREASE":
          result = await decreaseStock(storeId, { productId: product.productId, quantity, reason });
          break;
        case "WRITE_OFF":
          result = await writeOffStock(storeId, {
            productId: product.productId, quantity, type: values.writeOffType, reason,
          });
          break;
        case "ADJUST":
          result = await adjustStock(storeId, {
            productId: product.productId, countedQuantity, unitCost, reason,
          });
          break;
      }
      onSaved(
        `${result.productName}: stock changed from ${formatQty(result.previousQuantity)} to `
        + `${formatQty(result.newQuantity)} ${product.unit}.`,
      );
    } catch (error) {
      setServerError(error instanceof ApiError ? error.message : (error as Error).message);
      setSaving(false);
    }
  };

  const needsBatchDetails = action === "OPENING_STOCK" || action === "INCREASE";
  const needsReason = action !== "OPENING_STOCK";
  const quantityError = errors.quantity;

  return (
    <section className="ss-card ss-inventory-action" aria-labelledby="inventory-action-title">
      <div className="ss-inventory-action__head">
        <div>
          <h3 id="inventory-action-title">{actionTitle(action)}</h3>
          <p>{product.name} · current stock {formatQty(product.currentStock)} {product.unit}</p>
        </div>
        <button type="button" className="ss-btn" onClick={onCancel} disabled={saving}>Cancel</button>
      </div>
      {serverError && <div className="ss-banner ss-banner--error" role="alert">{serverError}</div>}
      <form className="ss-inventory-form" onSubmit={submit} noValidate>
        {action === "ADJUST" ? (
          <div className="ss-field">
            <label htmlFor="counted-quantity">Physical quantity counted ({product.unit})</label>
            <input id="counted-quantity" className="ss-input" inputMode="decimal" value={values.countedQuantity}
              onChange={(event) => set("countedQuantity", event.target.value)} aria-invalid={!!quantityError}
              aria-describedby={quantityError ? "inventory-quantity-error" : undefined} disabled={saving} />
            {quantityError && <span id="inventory-quantity-error" className="ss-error-text">{quantityError}</span>}
          </div>
        ) : (
          <div className="ss-field">
            <label htmlFor="stock-quantity">Quantity ({product.unit})</label>
            <input id="stock-quantity" className="ss-input" inputMode="decimal" value={values.quantity}
              onChange={(event) => set("quantity", event.target.value)} aria-invalid={!!quantityError}
              aria-describedby={quantityError ? "inventory-quantity-error" : undefined} disabled={saving} />
            {quantityError && <span id="inventory-quantity-error" className="ss-error-text">{quantityError}</span>}
          </div>
        )}

        {needsBatchDetails && (
          <>
            <div className="ss-field">
              <label htmlFor="stock-unit-cost">Unit cost</label>
              <input id="stock-unit-cost" className="ss-input" inputMode="decimal" value={values.unitCost}
                onChange={(event) => set("unitCost", event.target.value)} aria-invalid={!!errors.unitCost}
                aria-describedby={errors.unitCost ? "inventory-cost-error" : "inventory-cost-hint"} disabled={saving} />
              <span id={errors.unitCost ? "inventory-cost-error" : "inventory-cost-hint"}
                className={errors.unitCost ? "ss-error-text" : "ss-hint"}>
                {errors.unitCost ?? (action === "OPENING_STOCK" ? "Required for opening stock." : "Optional; defaults to the current product cost.")}
              </span>
            </div>
            <div className="ss-field">
              <label htmlFor="stock-batch-code">Batch code <span className="ss-muted">(optional)</span></label>
              <input id="stock-batch-code" className="ss-input" value={values.batchCode}
                onChange={(event) => set("batchCode", event.target.value)} aria-invalid={!!errors.batchCode} disabled={saving} />
              {errors.batchCode && <span className="ss-error-text">{errors.batchCode}</span>}
            </div>
            <div className="ss-field">
              <label htmlFor="manufactured-date">Manufactured date <span className="ss-muted">(optional)</span></label>
              <input id="manufactured-date" type="date" className="ss-input" value={values.manufacturedDate}
                onChange={(event) => set("manufacturedDate", event.target.value)} disabled={saving} />
            </div>
            <div className="ss-field">
              <label htmlFor="expiry-date">Expiry date <span className="ss-muted">(optional)</span></label>
              <input id="expiry-date" type="date" className="ss-input" value={values.expiryDate}
                onChange={(event) => set("expiryDate", event.target.value)} aria-invalid={!!errors.expiryDate} disabled={saving} />
              {errors.expiryDate && <span className="ss-error-text">{errors.expiryDate}</span>}
            </div>
          </>
        )}

        {action === "WRITE_OFF" && (
          <div className="ss-field">
            <label htmlFor="write-off-type">Write-off type</label>
            <select id="write-off-type" className="ss-input" value={values.writeOffType}
              onChange={(event) => set("writeOffType", event.target.value)} disabled={saving}>
              <option value="DAMAGE">Damaged</option>
              <option value="EXPIRED">Expired</option>
            </select>
          </div>
        )}

        {needsReason && (
          <div className="ss-field ss-inventory-form__wide">
            <label htmlFor="stock-reason">Reason</label>
            <textarea id="stock-reason" className="ss-input ss-textarea" value={values.reason} maxLength={255}
              onChange={(event) => set("reason", event.target.value)} aria-invalid={!!errors.reason}
              aria-describedby={errors.reason ? "inventory-reason-error" : undefined} disabled={saving} />
            {errors.reason && <span id="inventory-reason-error" className="ss-error-text">{errors.reason}</span>}
          </div>
        )}
        <div className="ss-inventory-form__actions ss-inventory-form__wide">
          <button type="button" className="ss-btn" onClick={onCancel} disabled={saving}>Cancel</button>
          <button type="submit" className="ss-btn ss-btn--primary" disabled={saving}>
            {saving ? "Saving…" : "Save stock change"}
          </button>
        </div>
      </form>
    </section>
  );
}

export default function InventoryPage() {
  const { storeId, role } = useStoreContext();
  const [searchParams, setSearchParams] = useSearchParams();
  const queryProductId = isValidProductId(searchParams.get("productId"));
  const [rows, setRows] = useState<StockRow[]>([]);
  const [stockSearch, setStockSearch] = useState("");
  const [stockStatus, setStockStatus] = useState<"all" | "low">("all");
  const [stockLoading, setStockLoading] = useState(true);
  const [stockError, setStockError] = useState<string | null>(null);
  const [movementRows, setMovementRows] = useState<StockMovement[]>([]);
  const [movementType, setMovementType] = useState<MovementType | "">("");
  const [from, setFrom] = useState("");
  const [to, setTo] = useState("");
  const [movementPage, setMovementPage] = useState(0);
  const [movementPageCount, setMovementPageCount] = useState(0);
  const [movementLoading, setMovementLoading] = useState(true);
  const [movementError, setMovementError] = useState<string | null>(null);
  const [actionForm, setActionForm] = useState<ActionForm | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const dateRangeInvalid = !!(from && to && to < from);

  useEffect(() => {
    if (storeId === null) {
      setStockLoading(false);
      setMovementLoading(false);
      return;
    }
    const controller = new AbortController();
    setStockLoading(true);
    setStockError(null);
    listStock(storeId, {
      search: stockSearch,
      categoryId: "",
      lowOnly: stockStatus === "low",
    }, controller.signal)
      .then(setRows)
      .catch((error) => {
        if (!controller.signal.aborted) setStockError((error as Error).message);
      })
      .finally(() => {
        if (!controller.signal.aborted) setStockLoading(false);
      });
    return () => controller.abort();
  }, [storeId, stockSearch, stockStatus, reloadKey]);

  useEffect(() => {
    if (storeId === null) return;
    const controller = new AbortController();
    setMovementLoading(true);
    setMovementError(null);
    if (dateRangeInvalid) {
      setMovementRows([]);
      setMovementPageCount(0);
      setMovementError("'To' date must be on or after the 'From' date.");
      setMovementLoading(false);
      return;
    }
    listMovements(storeId, {
      productId: queryProductId ?? undefined,
      type: movementType,
      from: from || undefined,
      to: to || undefined,
      page: movementPage,
      size: 20,
    }, controller.signal)
      .then((result) => {
        setMovementRows(result.items);
        setMovementPageCount(result.totalPages);
      })
      .catch((error) => {
        if (!controller.signal.aborted) setMovementError((error as Error).message);
      })
      .finally(() => {
        if (!controller.signal.aborted) setMovementLoading(false);
      });
    return () => controller.abort();
  }, [storeId, queryProductId, movementType, from, to, movementPage, reloadKey, dateRangeInvalid]);

  const productById = useMemo(() => new Map(rows.map((row) => [row.productId, row])), [rows]);
  const canEdit = role ? role !== "CASHIER" : true;

  if (storeId === null) {
    return (
      <div className="ss-state" role="status">
        <strong>No store selected.</strong> Configure the store context to view and update stock.
      </div>
    );
  }

  const selectedProduct = actionForm ? productById.get(actionForm.productId) : undefined;

  return (
    <div className="ss-page">
      <div className="ss-page__head">
        <div>
          <h2 className="ss-page__title">Inventory</h2>
          <p className="ss-page__sub">Review stock levels and record auditable stock changes.</p>
        </div>
      </div>

      {notice && <div className="ss-banner ss-banner--ok" role="status">{notice}</div>}

      {actionForm && selectedProduct && canEdit && (
        <ActionFormPanel
          key={`${actionForm.action}-${actionForm.productId}`}
          action={actionForm.action}
          product={selectedProduct}
          onCancel={() => setActionForm(null)}
          onSaved={(message) => {
            setNotice(message);
            setActionForm(null);
            setMovementPage(0);
            setReloadKey((key) => key + 1);
          }}
        />
      )}
      {actionForm && !selectedProduct && (
        <div className="ss-banner ss-banner--error" role="alert">
          Product details are unavailable. Reload the stock list and try again.
        </div>
      )}

      <section className="ss-inventory-section" aria-labelledby="stock-heading">
        <div className="ss-page__head">
          <div>
            <h3 id="stock-heading" className="ss-inventory-section__title">Current stock</h3>
            <p className="ss-page__sub">Opening stock is only available before other stock activity.</p>
          </div>
        </div>
        <div className="ss-toolbar">
          <div className="ss-field ss-field--grow">
            <label htmlFor="inventory-search">Search products</label>
            <input id="inventory-search" type="search" className="ss-input" value={stockSearch}
              onChange={(event) => setStockSearch(event.target.value)} placeholder="Search by name or SKU" />
          </div>
          <div className="ss-field">
            <label htmlFor="inventory-stock-status">Stock status</label>
            <select id="inventory-stock-status" className="ss-input" value={stockStatus}
              onChange={(event) => setStockStatus(event.target.value as "all" | "low")}>
              <option value="all">All products</option>
              <option value="low">Low or out of stock</option>
            </select>
          </div>
        </div>
        {stockError && (
          <div className="ss-banner ss-banner--error" role="alert">
            <span>{stockError}</span>
            <button type="button" className="ss-btn" onClick={() => setReloadKey((key) => key + 1)}>Try again</button>
          </div>
        )}
        {stockLoading && rows.length === 0 && <div className="ss-state" role="status">Loading stock…</div>}
        {!stockLoading && !stockError && rows.length === 0 && (
          <div className="ss-state"><strong>No products found.</strong> Add a product before recording stock.</div>
        )}
        {rows.length > 0 && (
          <div className={"ss-card ss-table-wrap" + (stockLoading ? " is-stale" : "")} aria-busy={stockLoading}>
            <table className="ss-table ss-inventory-stock-table">
              <thead>
                <tr>
                  <th scope="col">Product</th>
                  <th scope="col" className="num">On hand</th>
                  <th scope="col" className="num">Minimum</th>
                  <th scope="col">Status</th>
                  {canEdit && <th scope="col">Record change</th>}
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.productId}>
                    <td>
                      <Link className="ss-product-link" to={`/inventory?productId=${row.productId}#movements`}>
                        <div className="ss-cell-title">{row.name}</div>
                        <div className="ss-cell-sub">{row.sku}</div>
                      </Link>
                    </td>
                    <td className="num"><strong>{formatQty(row.currentStock)}</strong> <span className="ss-muted">{row.unit}</span></td>
                    <td className="num">{formatQty(row.minStockLevel)} <span className="ss-muted">{row.unit}</span></td>
                    <td>
                      <span className={`ss-badge ss-badge--${row.status === "OK" ? "ok" : row.status === "LOW" ? "low" : "out"}`}>
                        {STATUS_LABEL[row.status]}
                      </span>
                    </td>
                    {canEdit && (
                      <td className="ss-inventory-actions">
                        <button className="ss-btn ss-btn--small" type="button"
                          onClick={() => setActionForm({ action: "OPENING_STOCK", productId: row.productId })}>Opening</button>
                        <button className="ss-btn ss-btn--small" type="button"
                          onClick={() => setActionForm({ action: "INCREASE", productId: row.productId })}>Increase</button>
                        <button className="ss-btn ss-btn--small" type="button"
                          onClick={() => setActionForm({ action: "DECREASE", productId: row.productId })}>Decrease</button>
                        <button className="ss-btn ss-btn--small" type="button"
                          onClick={() => setActionForm({ action: "WRITE_OFF", productId: row.productId })}>Damaged / expired</button>
                        <button className="ss-btn ss-btn--small" type="button"
                          onClick={() => setActionForm({ action: "ADJUST", productId: row.productId })}>Adjust count</button>
                      </td>
                    )}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>

      <section id="movements" className="ss-inventory-section" aria-labelledby="movement-heading">
        <div className="ss-page__head">
          <div>
            <h3 id="movement-heading" className="ss-inventory-section__title">Movement history</h3>
            <p className="ss-page__sub">Every stock change is recorded in the inventory ledger.</p>
          </div>
        </div>
        <div className="ss-toolbar ss-inventory-filters">
          <div className="ss-field">
            <label htmlFor="movement-product">Product</label>
            <select id="movement-product" className="ss-input" value={queryProductId ?? ""}
              onChange={(event) => {
                const next = new URLSearchParams(searchParams);
                if (event.target.value) next.set("productId", event.target.value);
                else next.delete("productId");
                setSearchParams(next);
                setMovementPage(0);
              }}>
              <option value="">All products</option>
              {rows.map((row) => <option key={row.productId} value={row.productId}>{row.name} ({row.sku})</option>)}
            </select>
          </div>
          <div className="ss-field">
            <label htmlFor="movement-type">Movement type</label>
            <select id="movement-type" className="ss-input" value={movementType}
              onChange={(event) => {
                setMovementType(event.target.value as MovementType | "");
                setMovementPage(0);
              }}>
              <option value="">All types</option>
              {MOVEMENT_TYPES.map((option) => <option key={option.value} value={option.value}>{option.label}</option>)}
            </select>
          </div>
          <div className="ss-field">
            <label htmlFor="movement-from">From</label>
            <input id="movement-from" type="date" className="ss-input" value={from}
              onChange={(event) => {
                setFrom(event.target.value);
                setMovementPage(0);
              }} />
          </div>
          <div className="ss-field">
            <label htmlFor="movement-to">To</label>
            <input id="movement-to" type="date" className="ss-input" value={to}
              onChange={(event) => {
                setTo(event.target.value);
                setMovementPage(0);
              }} />
          </div>
        </div>
        {movementError && <div className="ss-banner ss-banner--error" role="alert">{movementError}</div>}
        {movementLoading && movementRows.length === 0 && <div className="ss-state" role="status">Loading movement history…</div>}
        {!movementLoading && !movementError && movementRows.length === 0 && (
          <div className="ss-state"><strong>No movements found.</strong> Try changing the filters or record a stock change.</div>
        )}
        {movementRows.length > 0 && (
          <>
            <div className={"ss-card ss-table-wrap" + (movementLoading ? " is-stale" : "")} aria-busy={movementLoading}>
              <table className="ss-table">
                <thead>
                  <tr>
                    <th scope="col">Date</th>
                    <th scope="col">Product</th>
                    <th scope="col">Movement</th>
                    <th scope="col" className="num">Change</th>
                    <th scope="col">Reason</th>
                    <th scope="col">Recorded by</th>
                  </tr>
                </thead>
                <tbody>
                  {movementRows.map((movement) => (
                    <tr key={movement.id}>
                      <td>{movementTime(movement.createdAt)}</td>
                      <td>
                        <div className="ss-cell-title">{movement.productName}</div>
                        <div className="ss-cell-sub">{movement.sku}</div>
                      </td>
                      <td>{movementLabel(movement.type)}</td>
                      <td className="num">
                        <strong className={movement.quantityChange < 0 ? "ss-quantity-negative" : "ss-quantity-positive"}>
                          {movement.quantityChange > 0 ? "+" : ""}{formatQty(movement.quantityChange)}
                        </strong>
                      </td>
                      <td>{movement.reason || <span className="ss-muted">—</span>}</td>
                      <td>{movement.createdByName || <span className="ss-muted">Unknown</span>}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <div className="ss-inventory-pagination">
              <span className="ss-muted">Page {movementPage + 1} of {Math.max(movementPageCount, 1)}</span>
              <div>
                <button type="button" className="ss-btn ss-btn--small" disabled={movementPage <= 0 || movementLoading}
                  onClick={() => setMovementPage((page) => page - 1)}>Previous</button>
                <button type="button" className="ss-btn ss-btn--small" disabled={movementPage + 1 >= movementPageCount || movementLoading}
                  onClick={() => setMovementPage((page) => page + 1)}>Next</button>
              </div>
            </div>
          </>
        )}
      </section>
    </div>
  );
}
