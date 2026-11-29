/**
 * API layer for products and stock.
 *
 * !! CONTRACT STATUS: UNVERIFIED !!
 * The Spring Boot ProductController / InventoryController were not available when this was written,
 * so the endpoints and JSON field names below are ASSUMED from the database schema and the Prompt 8/9
 * descriptions. Every assumption lives in this one file. When the real controllers exist, compare them
 * with the table below and adjust only this file.
 *
 * Assumed endpoints (all relative to /api/stores/{storeId}):
 *   GET    /stock?q=&categoryId=&lowOnly=&page=&size= -> PageResponse<StockRow> (or StockRow[])
 *   GET    /products/{id}                           -> ProductDetail
 *   POST   /products                                -> ProductDetail   body: ProductInput
 *   PUT    /products/{id}                           -> ProductDetail   body: ProductInput
 *   POST   /products/{id}/deactivate                -> 204
 *   GET    /stock/movements?productId=&type=&from=&to=&page=&size= -> PageResponse<StockMovement>
 *   POST   /stock/opening, /stock/increase, /stock/decrease,
 *          /stock/write-off, /stock/adjust              -> StockChangeResult
 *
 * Auth (Prompt 7 design): server-side session in an HttpOnly cookie plus Spring's CSRF cookie
 * (XSRF-TOKEN) echoed in the X-XSRF-TOKEN header on every write.
 */
import { createContext, useContext } from "react";
import type { StoreRole } from "../layouts/navigation";

// ------------------------------------------------------------------ context
export interface StoreContextValue {
  storeId: number | null;
  role?: StoreRole;
  currency?: string; // ISO code, from the stores table; defaults to INR
  onStoreUpdated?: (store: { name: string; currency: string }) => void;
}
export const StoreContext = createContext<StoreContextValue>({ storeId: null });
export const useStoreContext = () => useContext(StoreContext);

// -------------------------------------------------------------------- types
export type StockStatus = "OUT_OF_STOCK" | "LOW" | "OK";

export interface StockRow {
  productId: number;
  sku: string;
  name: string;
  categoryId: number | null;
  categoryName: string | null;
  unit: string;
  currentStock: number;
  minStockLevel: number;
  status: StockStatus;
  sellingPrice: number | null;
}

export interface ProductDetail {
  id: number;
  name: string;
  sku: string;
  categoryId: number | null;
  unit: string;
  purchasePrice: number; // cashiers do not see cost values, but they cannot open this form
  sellingPrice: number;
  minStockLevel: number;
  supplierId: number | null;
  leadTimeDays: number | null;
}

export type ProductInput = Omit<ProductDetail, "id">;

export interface StockFilters {
  search: string;
  categoryId: string; // "" = all
  lowOnly: boolean;
}

export type MovementType =
  | "OPENING_STOCK" | "PURCHASE_RECEIPT" | "SALE" | "SALE_CANCELLATION" | "SALES_RETURN"
  | "ADJUSTMENT_IN" | "ADJUSTMENT_OUT" | "DAMAGE" | "EXPIRED";

export interface StockMovement {
  id: number;
  productId: number;
  productName: string;
  sku: string;
  batchId: number;
  type: MovementType;
  quantityChange: number;
  unitCost: number | null;
  reason: string | null;
  createdByUserId: number | null;
  createdByName: string | null;
  createdAt: string;
}

export interface MovementFilters {
  productId?: number;
  type?: MovementType | "";
  from?: string;
  to?: string;
  page?: number;
  size?: number;
}

export interface PageResult<T> {
  items: T[];
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
}

export interface StockChangeResult {
  productId: number;
  productName: string;
  previousQuantity: number;
  newQuantity: number;
  movements: StockMovement[];
}

export interface StockChangeInput {
  productId: number;
  quantity: number;
  unitCost?: number;
  batchCode?: string;
  manufacturedDate?: string;
  expiryDate?: string;
  batchId?: number;
  type?: "DAMAGE" | "EXPIRED";
  reason?: string;
}

export interface StockAdjustmentInput {
  productId: number;
  countedQuantity: number;
  unitCost?: number;
  reason: string;
}

// ------------------------------------------------------------------- errors
export class ApiError extends Error {
  readonly status: number;

  constructor(status: number, message: string) {
    super(message);
    this.name = "ApiError";
    this.status = status;
  }
}

function defaultMessage(status: number): string {
  switch (status) {
    case 0: return "Cannot reach the server. Check your connection and try again.";
    case 401: return "Your session has expired. Please sign in again.";
    case 403: return "You do not have permission to do this.";
    case 404: return "This item no longer exists.";
    case 409: return "This conflicts with existing data (for example, a duplicate SKU).";
    case 422:
    case 400: return "Some of the entered values were rejected by the server.";
    default: return status >= 500 ? "The server had a problem. Please try again." : "The request failed.";
  }
}

// ------------------------------------------------------------------ request
const BASE = ((import.meta as unknown as { env?: { VITE_API_BASE_URL?: string } }).env?.VITE_API_BASE_URL ?? "").replace(/\/$/, "");

function xsrfToken(): string | null {
  const m = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
  return m ? decodeURIComponent(m[1]) : null;
}

export async function request<T>(
  path: string,
  opts: { method?: string; body?: unknown; signal?: AbortSignal; headers?: Record<string, string> } = {},
): Promise<T> {
  const method = opts.method ?? "GET";
  const headers: Record<string, string> = { Accept: "application/json", ...(opts.headers ?? {}) };
  if (opts.body !== undefined) headers["Content-Type"] = "application/json";
  if (method !== "GET") {
    const t = xsrfToken();
    if (t) headers["X-XSRF-TOKEN"] = t;
  }
  let res: Response;
  try {
    res = await fetch(BASE + path, {
      method,
      headers,
      credentials: "include",
      body: opts.body === undefined ? undefined : JSON.stringify(opts.body),
      signal: opts.signal,
    });
  } catch (e) {
    if ((e as Error).name === "AbortError") throw e;
    throw new ApiError(0, defaultMessage(0));
  }
  if (!res.ok) {
    let message = defaultMessage(res.status);
    try {
      const data = await res.json();
      const m = data?.message ?? data?.detail ?? data?.error;
      if (typeof m === "string" && m.trim()) message = m;
    } catch {
      /* body was not JSON; keep the default message */
    }
    throw new ApiError(res.status, message);
  }
  if (res.status === 204) return undefined as T;
  return (await res.json()) as T;
}

// ------------------------------------------------------------- normalizers
function reqNum(v: unknown, field: string): number {
  const n = typeof v === "string" ? Number(v) : (v as number);
  if (typeof n !== "number" || !Number.isFinite(n)) {
    throw new ApiError(0, `Unexpected server response: "${field}" is missing or not a number.`);
  }
  return n;
}
function optNum(v: unknown): number | null {
  if (v === null || v === undefined || v === "") return null;
  const n = Number(v);
  return Number.isFinite(n) ? n : null;
}
function statusFor(stock: number, min: number): StockStatus {
  return stock <= 0 ? "OUT_OF_STOCK" : stock <= min ? "LOW" : "OK";
}

function toStockRow(r: Record<string, unknown>): StockRow {
  const currentStock = reqNum(r.currentStock ?? r.quantity, "quantity");
  const minStockLevel = reqNum(r.minStockLevel, "minStockLevel");
  const s = r.status;
  return {
    productId: reqNum(r.productId, "productId"),
    sku: String(r.sku ?? ""),
    name: String(r.name ?? ""),
    categoryId: optNum(r.categoryId),
    categoryName: (r.categoryName as string | null | undefined) ?? null,
    unit: String(r.unit ?? ""),
    currentStock,
    minStockLevel,
    // Use the server's status when present; otherwise derive it with the same rule.
    status: s === "OUT_OF_STOCK" || s === "LOW" || s === "OK" ? s : statusFor(currentStock, minStockLevel),
    sellingPrice: optNum(r.sellingPrice),
  };
}

function toProduct(r: Record<string, unknown>): ProductDetail {
  return {
    id: reqNum(r.id, "id"),
    name: String(r.name ?? ""),
    sku: String(r.sku ?? ""),
    categoryId: optNum(r.categoryId),
    unit: String(r.unit ?? ""),
    purchasePrice: reqNum(r.purchasePrice, "purchasePrice"),
    sellingPrice: reqNum(r.sellingPrice, "sellingPrice"),
    minStockLevel: reqNum(r.minStockLevel, "minStockLevel"),
    supplierId: optNum(r.supplierId),
    leadTimeDays: optNum(r.leadTimeDays),
  };
}

// --------------------------------------------------------------- operations
const base = (storeId: number) => `/api/stores/${storeId}`;

export async function listStock(storeId: number, f: StockFilters, signal?: AbortSignal): Promise<StockRow[]> {
  const q = new URLSearchParams();
  if (f.search.trim()) q.set("q", f.search.trim());
  if (f.categoryId) q.set("categoryId", f.categoryId);
  if (f.lowOnly) q.set("lowOnly", "true");
  q.set("page", "0");
  q.set("size", "100");
  const qs = q.toString();
  const raw = await request<unknown>(`${base(storeId)}/stock${qs ? "?" + qs : ""}`, { signal });
  const list = Array.isArray(raw) ? raw : ((raw as { items?: unknown[]; content?: unknown[] })?.items
    ?? (raw as { content?: unknown[] })?.content ?? []);
  return (list as Record<string, unknown>[]).map(toStockRow);
}

function toMovement(r: Record<string, unknown>): StockMovement {
  return {
    id: reqNum(r.id, "id"),
    productId: reqNum(r.productId, "productId"),
    productName: String(r.productName ?? ""),
    sku: String(r.sku ?? ""),
    batchId: reqNum(r.batchId, "batchId"),
    type: String(r.type ?? r.movementType ?? "") as MovementType,
    quantityChange: reqNum(r.quantityChange, "quantityChange"),
    unitCost: optNum(r.unitCost),
    reason: (r.reason as string | null | undefined) ?? null,
    createdByUserId: optNum(r.createdByUserId),
    createdByName: (r.createdByName as string | null | undefined) ?? null,
    createdAt: String(r.createdAt ?? ""),
  };
}

function toPage<T>(raw: unknown, map: (item: Record<string, unknown>) => T, size: number): PageResult<T> {
  const page = raw as { items?: unknown[]; page?: unknown; size?: unknown; totalItems?: unknown; totalPages?: unknown };
  const items = Array.isArray(raw) ? raw : (Array.isArray(page?.items) ? page.items : []);
  return {
    items: (items as Record<string, unknown>[]).map(map),
    page: typeof page?.page === "number" ? page.page : 0,
    size: typeof page?.size === "number" ? page.size : size,
    totalItems: typeof page?.totalItems === "number" ? page.totalItems : items.length,
    totalPages: typeof page?.totalPages === "number" ? page.totalPages : (items.length ? 1 : 0),
  };
}

export async function listMovements(
  storeId: number,
  filters: MovementFilters,
  signal?: AbortSignal,
): Promise<PageResult<StockMovement>> {
  const q = new URLSearchParams();
  if (filters.productId !== undefined) q.set("productId", String(filters.productId));
  if (filters.type) q.set("type", filters.type);
  if (filters.from) q.set("from", filters.from);
  if (filters.to) q.set("to", filters.to);
  const page = filters.page ?? 0;
  const size = filters.size ?? 20;
  q.set("page", String(page));
  q.set("size", String(size));
  const raw = await request<unknown>(`${base(storeId)}/stock/movements?${q.toString()}`, { signal });
  return toPage(raw, toMovement, size);
}

export async function recordOpeningStock(storeId: number, input: StockChangeInput): Promise<StockChangeResult> {
  return request(`${base(storeId)}/stock/opening`, { method: "POST", body: input });
}

export async function increaseStock(storeId: number, input: StockChangeInput): Promise<StockChangeResult> {
  return request(`${base(storeId)}/stock/increase`, { method: "POST", body: input });
}

export async function decreaseStock(storeId: number, input: StockChangeInput): Promise<StockChangeResult> {
  return request(`${base(storeId)}/stock/decrease`, { method: "POST", body: input });
}

export async function writeOffStock(storeId: number, input: StockChangeInput): Promise<StockChangeResult> {
  return request(`${base(storeId)}/stock/write-off`, { method: "POST", body: input });
}

export async function adjustStock(storeId: number, input: StockAdjustmentInput): Promise<StockChangeResult> {
  return request(`${base(storeId)}/stock/adjust`, { method: "POST", body: input });
}

export async function getProduct(storeId: number, id: number, signal?: AbortSignal): Promise<ProductDetail> {
  return toProduct(await request<Record<string, unknown>>(`${base(storeId)}/products/${id}`, { signal }));
}

export async function createProduct(storeId: number, input: ProductInput): Promise<ProductDetail> {
  return toProduct(await request<Record<string, unknown>>(`${base(storeId)}/products`, { method: "POST", body: input }));
}

export async function updateProduct(storeId: number, id: number, input: ProductInput): Promise<ProductDetail> {
  return toProduct(await request<Record<string, unknown>>(`${base(storeId)}/products/${id}`, { method: "PUT", body: input }));
}

export async function deactivateProduct(storeId: number, id: number): Promise<void> {
  await request<void>(`${base(storeId)}/products/${id}/deactivate`, { method: "POST" });
}

// ---------------------------------------------------------------- formatting
export function formatQty(n: number): string {
  return new Intl.NumberFormat("en-IN", { maximumFractionDigits: 3 }).format(n);
}
export function formatMoney(n: number | null, currency = "INR"): string {
  if (n === null) return "–";
  return new Intl.NumberFormat("en-IN", { style: "currency", currency }).format(n);
}
export const STATUS_LABEL: Record<StockStatus, string> = {
  OUT_OF_STOCK: "Out of stock",
  LOW: "Low stock",
  OK: "In stock",
};
