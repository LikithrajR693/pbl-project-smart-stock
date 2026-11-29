// Dashboard API client for GET /api/stores/{storeId}/dashboard?days=&top=
//
// The section names (totalProducts, inventoryValue, todaySales, todayProfit, stockAlerts,
// bestSelling, highestProfit, lossMaking) come from HANDOFF.md (Prompt 13). The field names INSIDE
// each section are not in HANDOFF.md, so every lookup below lists the names it accepts.
// If DashboardDtos.java uses a name that is not listed, add it to that one pick(...) call.
//
// A section that is absent or null means "your role may not see it" (OWNER sees everything,
// MANAGER and CASHIER see less). It is returned as null and the page hides that card.

export type AlertLevel = 'CRITICAL' | 'LOW';

export interface AlertItem {
  productId: number | null;
  name: string;
  quantity: number | null;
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
  totalProducts: number | null;
  inventoryValue: number | null;
  sales: { revenue: number | null; invoices: number | null; discounts: number | null } | null;
  profit: { gross: number | null; marginPercent: number | null } | null;
  alerts: AlertItem[] | null;
  bestSelling: ProductRow[] | null;
  highestProfit: ProductRow[] | null;
  lossMaking: ProductRow[] | null;
}

export class ApiError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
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
    profit: num(pick(r, 'profit', 'netProfit', 'result', 'grossProfit')),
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
        quantity: num(pick(a, 'quantity', 'stock', 'currentStock', 'quantityOnHand')),
        level,
      });
    }
  };
  if (Array.isArray(v)) add(v);
  else if (isObj(v)) {
    add(pick(v, 'critical', 'criticalItems') ?? [], 'CRITICAL');
    add(pick(v, 'low', 'lowItems') ?? [], 'LOW');
  } else shapeError('stock alert list');
  return out;
}

export function normalizeDashboard(raw: unknown): Dashboard {
  if (!isObj(raw)) shapeError('response');
  const sales = section(raw.todaySales, 'sales section');
  const profit = section(raw.todayProfit, 'profit section');
  return {
    totalProducts: num(raw.totalProducts),
    inventoryValue: num(raw.inventoryValue),
    sales: sales && {
      revenue: num(pick(sales, 'netRevenue', 'revenue', 'sales', 'netSales')),
      invoices: num(pick(sales, 'invoiceCount', 'invoices', 'count')),
      discounts: num(pick(sales, 'discounts', 'discountTotal', 'totalDiscount')),
    },
    profit: profit && {
      gross: num(pick(profit, 'grossProfit', 'profit', 'gross')),
      marginPercent: num(pick(profit, 'marginPercent', 'grossMarginPercent', 'margin')),
    },
    alerts: alertRows(raw.stockAlerts),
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
  let res: Response;
  try {
    res = await fetch(`/api/stores/${storeId}/dashboard?days=${days}&top=${top}`, {
      credentials: 'include',
      headers: { Accept: 'application/json' },
      signal,
    });
  } catch (e) {
    if ((e as Error).name === 'AbortError') throw e;
    throw new ApiError(0, 'Could not reach the server. Check that the backend is running and try again.');
  }
  if (!res.ok) {
    const message =
      res.status === 401 ? 'Your session has ended. Sign in again to see the dashboard.'
      : res.status === 403 ? 'Your role does not have access to this store’s dashboard.'
      : res.status === 404 ? 'The dashboard endpoint was not found. The backend DashboardController may not be built yet.'
      : `The server could not load the dashboard (error ${res.status}).`;
    throw new ApiError(res.status, message);
  }
  let body: unknown;
  try {
    body = await res.json();
  } catch {
    throw new ApiError(res.status, 'The server sent a response that is not valid JSON.');
  }
  return normalizeDashboard(body);
}
