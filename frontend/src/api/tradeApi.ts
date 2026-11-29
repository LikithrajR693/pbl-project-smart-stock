/**
 * API layer for billing (sales invoices) and purchasing (purchase orders, goods receipts).
 *
 * WHAT IS VERIFIED vs ASSUMED
 *  - Request/response FIELD NAMES come from the real backend records:
 *      billing/BillingDtos.java and purchasing/PurchasingDtos.java.
 *  - URL PATHS are NOT verified: BillingController, SupplierController and PurchaseController do not exist
 *    in the repository yet (HANDOFF: Prompt 10 batch 2, Prompt 11 batches 2-3). The paths below follow the
 *    existing /api/stores/{storeId}/... convention. When the controllers exist, compare and fix ONLY the
 *    `PATH` table below.
 *
 *      POST /api/stores/{s}/invoices                       header Idempotency-Key  -> CreatedInvoice
 *      GET  /api/stores/{s}/suppliers                                              -> SupplierResponse[]
 *      GET  /api/stores/{s}/purchase-orders?status=&supplierId=&page=&size=        -> PurchaseOrderPage
 *      GET  /api/stores/{s}/purchase-orders/{id}                                   -> PurchaseOrderResponse
 *      POST /api/stores/{s}/purchase-orders                header Idempotency-Key  -> CreatedPurchaseOrder
 *      POST /api/stores/{s}/purchase-orders/{id}/receipts  header Idempotency-Key  -> ReceivedGoods
 *
 *  - Product search uses the endpoints documented in HANDOFF (Prompt 8): GET /products?q=&status=active...
 *    and the stock list, whose real shape is inventory/InventoryDtos.StockItem.
 */
import { ApiError, listStock, request } from "./stockApi";

const PATH = {
  products: (s: number) => `/api/stores/${s}/products`,
  invoices: (s: number) => `/api/stores/${s}/invoices`,
  suppliers: (s: number) => `/api/stores/${s}/suppliers`,
  purchaseOrders: (s: number) => `/api/stores/${s}/purchase-orders`,
  purchaseOrder: (s: number, id: number) => `/api/stores/${s}/purchase-orders/${id}`,
  receipts: (s: number, id: number) => `/api/stores/${s}/purchase-orders/${id}/receipts`,
};

// -------------------------------------------------------------------- types
export type PaymentMethod = "CASH" | "CARD" | "UPI" | "CREDIT" | "OTHER";
export const PAYMENT_METHODS: { value: PaymentMethod; label: string }[] = [
  { value: "CASH", label: "Cash" },
  { value: "CARD", label: "Card" },
  { value: "UPI", label: "UPI" },
  { value: "CREDIT", label: "Credit" },
  { value: "OTHER", label: "Other" },
];

export interface SellableProduct {
  id: number;
  name: string;
  sku: string;
  unit: string;
  sellingPrice: number;
  /** null = unknown (stock lookup failed); the server still refuses to oversell */
  available: number | null;
}

export interface CatalogProduct {
  id: number;
  name: string;
  sku: string;
  unit: string;
  purchasePrice: number | null; // null for cashiers
}

export interface InvoiceRequest {
  customerName?: string;
  customerPhone?: string;
  paymentMethod: PaymentMethod;
  discountAmount?: number;
  items: { productId: number; quantity: number }[];
}

export interface InvoiceItem {
  id: number; productId: number; productName: string; sku: string;
  quantity: number; unitPrice: number; discountAmount: number; lineTotal: number;
}
export interface Invoice {
  id: number; invoiceNumber: string; status: string; invoiceDate: string;
  customerName: string | null; customerPhone: string | null; paymentMethod: PaymentMethod | null;
  subtotalAmount: number; discountAmount: number; taxAmount: number; totalAmount: number;
  createdByName: string | null; items: InvoiceItem[];
}
export interface CreatedInvoice { invoice: Invoice; duplicate: boolean }

export type PurchaseOrderStatus = "DRAFT" | "ORDERED" | "PARTIALLY_RECEIVED" | "RECEIVED" | "CANCELLED";
export const PO_STATUS_LABEL: Record<PurchaseOrderStatus, string> = {
  DRAFT: "Draft", ORDERED: "Ordered", PARTIALLY_RECEIVED: "Partly received", RECEIVED: "Received", CANCELLED: "Cancelled",
};

export interface Supplier { id: number; name: string; active: boolean; defaultLeadTimeDays: number }

export interface PurchaseOrderInput {
  supplierId: number;
  orderDate?: string;
  expectedDeliveryDate?: string;
  taxAmount?: number;
  notes?: string;
  placeOrder: boolean;
  items: { productId: number; quantity: number; unitPrice?: number }[];
}

export interface PurchaseOrderSummary {
  id: number; poNumber: string; status: PurchaseOrderStatus; supplierId: number; supplierName: string;
  orderDate: string; expectedDeliveryDate: string | null; totalAmount: number;
}
export interface PurchaseOrderItem {
  id: number; productId: number; productName: string; sku: string;
  quantityOrdered: number; quantityReceived: number; quantityRemaining: number; unitPrice: number; lineTotal: number;
}
export interface ReceiptLine {
  purchaseOrderItemId: number; productId: number; productName: string; sku: string;
  quantity: number; unitCost: number; batchId: number; expiryDate: string | null;
}
export interface Receipt {
  id: number; receiptNumber: string; receivedAt: string; supplierInvoiceNumber: string | null;
  notes: string | null; receivedByName: string | null; lines: ReceiptLine[];
}
export interface PurchaseOrder extends PurchaseOrderSummary {
  subtotalAmount: number; taxAmount: number; notes: string | null; createdByName: string | null;
  items: PurchaseOrderItem[]; receipts: Receipt[];
}
export interface CreatedPurchaseOrder { order: PurchaseOrder; duplicate: boolean }

export interface ReceiptInput {
  supplierInvoiceNumber?: string;
  notes?: string;
  items: {
    purchaseOrderItemId: number; quantity: number; unitCost?: number;
    batchCode?: string; manufacturedDate?: string; expiryDate?: string;
  }[];
}
export interface ReceivedGoods { receipt: Receipt; orderStatus: PurchaseOrderStatus; duplicate: boolean }

export interface PurchaseOrderFilters { status: PurchaseOrderStatus | ""; supplierId: string; page: number; size: number }
export interface Paged<T> { items: T[]; page: number; size: number; totalItems: number; totalPages: number }

// -------------------------------------------------------------- normalizers
type R = Record<string, unknown>;
function num(v: unknown, field: string): number {
  const n = typeof v === "string" ? Number(v) : (v as number);
  if (typeof n !== "number" || !Number.isFinite(n)) {
    throw new ApiError(0, `Unexpected server response: "${field}" is missing or not a number.`);
  }
  return n;
}
const optNum = (v: unknown): number | null => (v === null || v === undefined || v === "" || !Number.isFinite(Number(v)) ? null : Number(v));
const str = (v: unknown): string => (v === null || v === undefined ? "" : String(v));
const optStr = (v: unknown): string | null => (v === null || v === undefined || v === "" ? null : String(v));
const arr = (v: unknown): R[] => (Array.isArray(v) ? (v as R[]) : []);
const rec = (v: unknown): R => (v && typeof v === "object" ? (v as R) : {});

function pageOf<T>(raw: unknown, map: (r: R) => T, size: number): Paged<T> {
  const p = rec(raw);
  const list = Array.isArray(raw) ? (raw as R[]) : arr(p.items ?? p.content);
  return {
    items: list.map(map),
    page: typeof p.page === "number" ? p.page : 0,
    size: typeof p.size === "number" ? p.size : size,
    totalItems: typeof p.totalItems === "number" ? p.totalItems : list.length,
    totalPages: typeof p.totalPages === "number" ? p.totalPages : (list.length ? 1 : 0),
  };
}

function toInvoice(r: R): Invoice {
  return {
    id: num(r.id, "id"), invoiceNumber: str(r.invoiceNumber), status: str(r.status), invoiceDate: str(r.invoiceDate),
    customerName: optStr(r.customerName), customerPhone: optStr(r.customerPhone),
    paymentMethod: (optStr(r.paymentMethod) as PaymentMethod | null),
    subtotalAmount: num(r.subtotalAmount, "subtotalAmount"), discountAmount: num(r.discountAmount, "discountAmount"),
    taxAmount: num(r.taxAmount, "taxAmount"), totalAmount: num(r.totalAmount, "totalAmount"),
    createdByName: optStr(r.createdByName),
    items: arr(r.items).map((i) => ({
      id: num(i.id, "item.id"), productId: num(i.productId, "item.productId"), productName: str(i.productName), sku: str(i.sku),
      quantity: num(i.quantity, "item.quantity"), unitPrice: num(i.unitPrice, "item.unitPrice"),
      discountAmount: num(i.discountAmount, "item.discountAmount"), lineTotal: num(i.lineTotal, "item.lineTotal"),
    })),
  };
}

function toSummary(r: R): PurchaseOrderSummary {
  return {
    id: num(r.id, "id"), poNumber: str(r.poNumber), status: str(r.status) as PurchaseOrderStatus,
    supplierId: num(r.supplierId, "supplierId"), supplierName: str(r.supplierName),
    orderDate: str(r.orderDate), expectedDeliveryDate: optStr(r.expectedDeliveryDate), totalAmount: num(r.totalAmount, "totalAmount"),
  };
}
function toReceipt(r: R): Receipt {
  return {
    id: num(r.id, "receipt.id"), receiptNumber: str(r.receiptNumber), receivedAt: str(r.receivedAt),
    supplierInvoiceNumber: optStr(r.supplierInvoiceNumber), notes: optStr(r.notes), receivedByName: optStr(r.receivedByName),
    lines: arr(r.lines).map((l) => ({
      purchaseOrderItemId: num(l.purchaseOrderItemId, "line.purchaseOrderItemId"), productId: num(l.productId, "line.productId"),
      productName: str(l.productName), sku: str(l.sku), quantity: num(l.quantity, "line.quantity"),
      unitCost: num(l.unitCost, "line.unitCost"), batchId: num(l.batchId, "line.batchId"), expiryDate: optStr(l.expiryDate),
    })),
  };
}
function toOrder(r: R): PurchaseOrder {
  return {
    ...toSummary(r),
    subtotalAmount: num(r.subtotalAmount, "subtotalAmount"), taxAmount: num(r.taxAmount, "taxAmount"),
    notes: optStr(r.notes), createdByName: optStr(r.createdByName),
    items: arr(r.items).map((i) => ({
      id: num(i.id, "item.id"), productId: num(i.productId, "item.productId"), productName: str(i.productName), sku: str(i.sku),
      quantityOrdered: num(i.quantityOrdered, "quantityOrdered"), quantityReceived: num(i.quantityReceived, "quantityReceived"),
      quantityRemaining: num(i.quantityRemaining, "quantityRemaining"), unitPrice: num(i.unitPrice, "unitPrice"),
      lineTotal: num(i.lineTotal, "lineTotal"),
    })),
    receipts: arr(r.receipts).map(toReceipt),
  };
}

// ------------------------------------------------------------ product search
function productsQuery(q: string): string {
  const p = new URLSearchParams({ active: "true", sort: "name", ascending: "true", page: "0", size: "20" });
  if (q.trim()) p.set("q", q.trim());
  return p.toString();
}

async function fetchProducts(storeId: number, q: string, signal?: AbortSignal): Promise<R[]> {
  const raw = await request<unknown>(`${PATH.products(storeId)}?${productsQuery(q)}`, { signal });
  const p = rec(raw);
  return Array.isArray(raw) ? (raw as R[]) : arr(p.items ?? p.content);
}

/** Billing search: price from the product, availability from the stock list (merged by product id). */
export async function searchSellable(storeId: number, q: string, signal?: AbortSignal): Promise<SellableProduct[]> {
  const [products, stock] = await Promise.all([
    fetchProducts(storeId, q, signal),
    listStock(storeId, { search: q, categoryId: "", lowOnly: false }, signal).catch((e) => {
      if ((e as Error).name === "AbortError") throw e;
      return null; // availability is a convenience; the server enforces stock
    }),
  ]);
  const available = new Map<number, number>();
  stock?.forEach((s) => available.set(s.productId, s.currentStock));
  return products
    .filter((p) => p.active !== false)
    .map((p) => {
      const id = num(p.id, "id");
      return {
        id, name: str(p.name), sku: str(p.sku), unit: str(p.unit),
        sellingPrice: num(p.sellingPrice, "sellingPrice"),
        available: stock ? (available.get(id) ?? 0) : null,
      };
    });
}

/** Purchasing search: purchasePrice is only a hint; cashiers get null (they cannot open Purchases anyway). */
export async function searchCatalog(storeId: number, q: string, signal?: AbortSignal): Promise<CatalogProduct[]> {
  const products = await fetchProducts(storeId, q, signal);
  return products
    .filter((p) => p.active !== false)
    .map((p) => ({ id: num(p.id, "id"), name: str(p.name), sku: str(p.sku), unit: str(p.unit), purchasePrice: optNum(p.purchasePrice) }));
}

// ----------------------------------------------------------------- billing
export async function createInvoice(
  storeId: number, body: InvoiceRequest, idempotencyKey: string, signal?: AbortSignal,
): Promise<CreatedInvoice> {
  const raw = rec(await request<unknown>(PATH.invoices(storeId), {
    method: "POST", body, signal, headers: { "Idempotency-Key": idempotencyKey },
  }));
  return { invoice: toInvoice(rec(raw.invoice)), duplicate: raw.duplicate === true };
}

// -------------------------------------------------------------- purchasing
export async function listSuppliers(storeId: number, signal?: AbortSignal): Promise<Supplier[]> {
  const raw = await request<unknown>(PATH.suppliers(storeId), { signal });
  const p = rec(raw);
  const list = Array.isArray(raw) ? (raw as R[]) : arr(p.items ?? p.content);
  return list.map((s) => ({
    id: num(s.id, "id"), name: str(s.name), active: s.active !== false, defaultLeadTimeDays: optNum(s.defaultLeadTimeDays) ?? 1,
  }));
}

export async function listPurchaseOrders(
  storeId: number, f: PurchaseOrderFilters, signal?: AbortSignal,
): Promise<Paged<PurchaseOrderSummary>> {
  const q = new URLSearchParams({ page: String(f.page), size: String(f.size) });
  if (f.status) q.set("status", f.status);
  if (f.supplierId) q.set("supplierId", f.supplierId);
  return pageOf(await request<unknown>(`${PATH.purchaseOrders(storeId)}?${q}`, { signal }), toSummary, f.size);
}

export async function getPurchaseOrder(storeId: number, id: number, signal?: AbortSignal): Promise<PurchaseOrder> {
  return toOrder(rec(await request<unknown>(PATH.purchaseOrder(storeId, id), { signal })));
}

export async function createPurchaseOrder(
  storeId: number, body: PurchaseOrderInput, idempotencyKey: string,
): Promise<CreatedPurchaseOrder> {
  const raw = rec(await request<unknown>(PATH.purchaseOrders(storeId), {
    method: "POST", body, headers: { "Idempotency-Key": idempotencyKey },
  }));
  return { order: toOrder(rec(raw.order)), duplicate: raw.duplicate === true };
}

export async function receiveGoods(
  storeId: number, orderId: number, body: ReceiptInput, idempotencyKey: string,
): Promise<ReceivedGoods> {
  const raw = rec(await request<unknown>(PATH.receipts(storeId, orderId), {
    method: "POST", body, headers: { "Idempotency-Key": idempotencyKey },
  }));
  return { receipt: toReceipt(rec(raw.receipt)), orderStatus: str(raw.orderStatus) as PurchaseOrderStatus, duplicate: raw.duplicate === true };
}

// ------------------------------------------------------------------ helpers
/**
 * One Idempotency-Key per logical submission. Retrying the SAME payload (after a network error or a
 * lost response) reuses the key, so the server returns the original record instead of creating a
 * second one. The server does not detect "same key, different body", so a changed payload gets a new key.
 */
export function createKeyTracker() {
  let lastBody = "";
  let key = "";
  return {
    keyFor(payload: unknown): string {
      const body = JSON.stringify(payload);
      if (!key || body !== lastBody) {
        key = crypto.randomUUID();
        lastBody = body;
      }
      return key;
    },
    reset() { key = ""; lastBody = ""; },
  };
}

export function formatDate(iso: string | null): string {
  if (!iso) return "–";
  const d = new Date(iso.length === 10 ? iso + "T00:00:00" : iso);
  return Number.isNaN(d.getTime()) ? iso : new Intl.DateTimeFormat("en-IN", { dateStyle: "medium" }).format(d);
}
export function formatDateTime(iso: string): string {
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? iso : new Intl.DateTimeFormat("en-IN", { dateStyle: "medium", timeStyle: "short" }).format(d);
}
