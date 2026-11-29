// Dashboard API client for GET /api/stores/{storeId}/dashboard?days=&top=
//
// The response shape follows DashboardDtos and ProfitCalculator.ProductProfit. Keep any
// compatibility aliases for older response names localized in the pick(...) calls below.
//
// A section that is absent or null means "your role may not see it" (OWNER sees everything,
// MANAGER and CASHIER see less). It is returned as null and the page hides that card.

import { ApiError, request } from "./stockApi";
export { ApiError } from "./stockApi";

export type AlertLevel = 'CRITICAL' | 'LOW';

export interface AlertItem {
  productId: number | null;
  name: string;
  sku: string;
  unit: string;
  quantity: number | null;
  minStockLevel: number | null;
  avgDailySales: number | null;
  daysOfStockLeft: number | null;
  leadTimeDays: number | null;
  reason: string;
  level: AlertLevel;
}

export interface ProductRow {
  productId: number | null;
  name: string;
  units: number | null;
  revenue: number | null;
  profit: number | null;
}

export interface Dashboard {
  currency: string | null;
  totalProducts: number | null;
  inventoryValue: number | null;
  sales: { revenue: number | null; invoices: number | null; discounts: number | null } | null;
  profit: { gross: number | null; marginPercent: number | null } | null;
  alerts: AlertItem[] | null;
  alertCounts: { critical: number; low: number } | null;
  bestSelling: ProductRow[] | null;
  highestProfit: ProductRow[] | null;
  lossMaking: ProductRow[] | null;
}

type Obj = Record<string, unknown>;
const isObj = (v: unknown): v is Obj => typeof v === 'object' && v !== null && !Array.isArray(v);

function pick(o: Obj, ...keys: string[]): unknown {
  for (const k of keys) if (o[k] !== undefined) return o[k];
  return undefined;
}

function num(v: unknown): number | null {
  if (v === null || v === undefined || v === '') return null;
  const n = Number(v);
  return Number.isFinite(n) ? n : null;
}

function str(v: unknown): string {
  return v === null || v === undefined ? '' : String(v);
}

function shapeError(what: string): never {
  throw new ApiError(200, `The server sent a ${what} the dashboard does not understand.`);
}

function section(v: unknown, what: string): Obj | null {
  if (v === null || v === undefined) return null;
  return isObj(v) ? v : shapeError(what);
}

function productRows(v: unknown, what: string): ProductRow[] | null {
  if (v === null || v === undefined) return null;
  if (!Array.isArray(v)) shapeError(what);
  return v.filter(isObj).map((r) => ({
    productId: num(pick(r, 'productId', 'id')),
    name: str(pick(r, 'name', 'productName')) || 'Unnamed product',
    units: num(pick(r, 'unitsSold', 'quantitySold', 'units', 'quantity')),
    revenue: num(pick(r, 'netRevenue', 'revenue', 'sales', 'netSales')),
    profit: num(pick(r, 'profitAfterWriteOffs', 'profit', 'netProfit', 'result', 'grossProfit')),
  }));
}

function alertRows(v: unknown): AlertItem[] | null {
  if (v === null || v === undefined) return null;
  const out: AlertItem[] = [];
  const add = (arr: unknown, forced?: AlertLevel) => {
    if (!Array.isArray(arr)) shapeError('stock alert list');
    for (const a of arr) {
      if (!isObj(a)) continue;
      const level: AlertLevel =
        forced ?? (str(pick(a, 'level', 'severity', 'status')).toUpperCase() === 'CRITICAL' ? 'CRITICAL' : 'LOW');
      out.push({
        productId: num(pick(a, 'productId', 'id')),
        name: str(pick(a, 'name', 'productName')) || 'Unnamed product',
        sku: str(pick(a, 'sku')),
        unit: str(pick(a, 'unit')),
        quantity: num(pick(a, 'quantity', 'stock', 'currentStock', 'quantityOnHand')),
        minStockLevel: num(pick(a, 'minStockLevel', 'minimumStockLevel')),
        avgDailySales: num(pick(a, 'avgDailySales', 'averageDailySales')),
        daysOfStockLeft: num(pick(a, 'daysOfStockLeft', 'daysRemaining')),
        leadTimeDays: num(pick(a, 'leadTimeDays', 'supplierLeadTimeDays')),
        reason: str(pick(a, 'reason')),
        level,
      });
    }
  };
  if (Array.isArray(v)) add(v);
  else if (isObj(v)) {
    add(pick(v, 'criticalProducts', 'critical', 'criticalItems') ?? [], 'CRITICAL');
    add(pick(v, 'lowStockProducts', 'low', 'lowItems') ?? [], 'LOW');
  } else shapeError('stock alert list');
  return out;
}

export function normalizeDashboard(raw: unknown): Dashboard {
  if (!isObj(raw)) shapeError('response');
  const sales = section(raw.todaySales, 'sales section');
  const profit = section(raw.todayProfit, 'profit section');
  const stockAlerts = section(raw.stockAlerts, 'stock alert section');
  const alerts = alertRows(stockAlerts);
  return {
    currency: typeof raw.currency === 'string' && raw.currency.trim() ? raw.currency : null,
    totalProducts: num(raw.totalProducts),
    inventoryValue: num(raw.inventoryValue),
    sales: sales && {
      revenue: num(pick(sales, 'netRevenue', 'revenue', 'sales', 'netSales')),
      invoices: num(pick(sales, 'invoiceCount', 'invoices', 'count')),
      discounts: num(pick(sales, 'discountsGiven', 'discounts', 'discountTotal', 'totalDiscount')),
    },
    profit: profit && {
      gross: num(pick(profit, 'grossProfit', 'profit', 'gross')),
      marginPercent: num(pick(profit, 'grossMarginPercent', 'marginPercent', 'margin')),
    },
    alerts,
    alertCounts: stockAlerts ? {
      critical: num(pick(stockAlerts, 'criticalCount')) ?? alerts?.filter((alert) => alert.level === 'CRITICAL').length ?? 0,
      low: num(pick(stockAlerts, 'lowCount')) ?? alerts?.filter((alert) => alert.level === 'LOW').length ?? 0,
    } : null,
    bestSelling: productRows(raw.bestSelling, 'best-selling list'),
    highestProfit: productRows(raw.highestProfit, 'profit list'),
    lossMaking: productRows(raw.lossMaking, 'loss-making list'),
  };
}

export async function fetchDashboard(
  storeId: number,
  days: number,
  top: number,
  signal: AbortSignal,
): Promise<Dashboard> {
  try {
    const query = new URLSearchParams({ days: String(days), top: String(top) });
    const body = await request<unknown>(`/api/stores/${storeId}/dashboard?${query}`, { signal });
    return normalizeDashboard(body);
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) {
      throw new ApiError(404, 'The dashboard endpoint was not found. The backend DashboardController may not be built yet.');
    }
    throw error;
  }
}
