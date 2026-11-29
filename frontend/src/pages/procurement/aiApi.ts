// Procurement recommendation API client.
//
// The backend returns a rule-based estimate from recorded sales and stock. It does not provide
// external market prices or claim to use a machine-learning forecasting service.
//   GET /api/stores/{storeId}/procurement/recommendations            -> array, or { items | recommendations: [...] }
//   GET /api/stores/{storeId}/procurement/recommendations/{productId} -> one item plus the series below
// Each lookup lists the field names it accepts; add your real name to that one pick(...) call.
// Missing numbers stay null and are shown as "–"; nothing is ever filled in or invented.

import { ApiError, request } from '../../api/stockApi';

export type Priority = 'CRITICAL' | 'HIGH' | 'MEDIUM' | 'LOW';
export type Trend = 'RISING' | 'FALLING' | 'STABLE';

export interface Point { date: string; value: number; low: number | null; high: number | null }

export interface Rec {
  productId: number;
  name: string;
  unit: string;
  currentStock: number | null;          // observed
  forecastUnits: number | null;         // forecast (total demand over the horizon)
  horizonDays: number | null;
  stockoutDays: number | null;          // calculated
  stockoutDate: string | null;          // calculated
  price: number | null;                 // observed (latest market price)
  priceUnit: string;
  priceDate: string | null;
  trend: Trend | null;                  // calculated from observed prices
  trendPercent: number | null;
  priority: Priority | null;            // calculated
  recommendedQty: number | null;        // calculated
  buyBy: string | null;                 // calculated
  raps: number | null;                  // calculated
  explanation: string[];
}

export interface Detail extends Rec {
  salesHistory: Point[];                // observed
  demandForecast: Point[];              // forecast
  priceHistory: Point[];                // observed
  priceForecast: Point[];               // forecast (optional)
}

type Obj = Record<string, unknown>;
const isObj = (v: unknown): v is Obj => typeof v === 'object' && v !== null && !Array.isArray(v);
const pick = (o: Obj, ...k: string[]): unknown => { for (const key of k) if (o[key] !== undefined) return o[key]; return undefined; };
const num = (v: unknown): number | null => (v === null || v === undefined || v === '' ? null : Number.isFinite(Number(v)) ? Number(v) : null);
const str = (v: unknown): string => (v === null || v === undefined ? '' : String(v));
const shape = (what: string): never => { throw new ApiError(200, `The server sent ${what} the page does not understand.`); };

const PRIORITIES: Priority[] = ['CRITICAL', 'HIGH', 'MEDIUM', 'LOW'];
const TREND_ALIASES: Record<string, Trend> = {
  RISING: 'RISING', UP: 'RISING', INCREASING: 'RISING',
  FALLING: 'FALLING', DOWN: 'FALLING', DECREASING: 'FALLING',
  STABLE: 'STABLE', FLAT: 'STABLE', STEADY: 'STABLE',
};

function series(v: unknown, what: string): Point[] {
  if (v === null || v === undefined) return [];
  if (!Array.isArray(v)) return shape(what);
  const out: Point[] = [];
  for (const r of v) {
    if (!isObj(r)) continue;
    const date = str(pick(r, 'date', 'observationDate', 'observation_date', 'day'));
    const value = num(pick(r, 'value', 'units', 'quantity', 'predictedUnits', 'predicted_units', 'forecast', 'price', 'modalPrice'));
    if (!date || value === null) continue;
    out.push({
      date,
      value,
      low: num(pick(r, 'low', 'lower', 'lowerBound', 'lower_bound')),
      high: num(pick(r, 'high', 'upper', 'upperBound', 'upper_bound')),
    });
  }
  return out;
}

function explanation(v: unknown): string[] {
  if (v === null || v === undefined) return [];
  const items = Array.isArray(v) ? v : [v];
  return items
    .map((x) => (isObj(x) ? str(pick(x, 'text', 'message', 'reason')) : str(x)))
    .map((s) => s.trim())
    .filter(Boolean);
}

function rec(r: Obj): Rec {
  const productId = num(pick(r, 'productId', 'product_id', 'id'));
  if (productId === null) shape('a recommendation without a product id');
  const marketPrice = pick(r, 'marketPrice', 'market_price');
  const nested = isObj(marketPrice) ? marketPrice : null;
  const m: Obj = nested ?? r;
  const priority = str(pick(r, 'priority', 'procurementPriority', 'procurement_priority')).toUpperCase();
  return {
    productId: productId as number,
    name: str(pick(r, 'name', 'productName', 'product_name')) || 'Unnamed product',
    unit: str(pick(r, 'unit', 'stockUnit', 'stock_unit')),
    currentStock: num(pick(r, 'currentStock', 'current_stock', 'quantityOnHand', 'stock')),
    forecastUnits: num(pick(r, 'forecastUnits', 'forecast_units', 'forecastDemand', 'demandForecastTotal')),
    horizonDays: num(pick(r, 'horizonDays', 'horizon_days', 'forecastHorizonDays')),
    stockoutDays: num(pick(r, 'stockoutDays', 'stockout_days', 'daysToStockout', 'daysUntilStockout', 'days_until_stockout')),
    stockoutDate: str(pick(r, 'stockoutDate', 'stockout_date', 'estimatedStockoutDate', 'estimated_stockout_date')) || null,
    price: num(nested ? pick(m, 'price', 'modalPrice', 'currentPrice') : pick(r, 'marketPrice', 'market_price', 'currentMarketPrice', 'modalPrice')),
    priceUnit: str(pick(m, 'priceUnit', 'price_unit', 'unit')),
    priceDate: str(pick(m, 'priceDate', 'price_date', 'date', 'observationDate', 'observation_date')) || null,
    trend: TREND_ALIASES[str(pick(m, 'trend', 'priceTrend', 'price_trend')).toUpperCase()] ?? null,
    trendPercent: num(pick(m, 'trendPercent', 'trend_percent', 'changePercent', 'priceChangePercent')),
    priority: (PRIORITIES as string[]).includes(priority) ? (priority as Priority) : null,
    recommendedQty: num(pick(r, 'recommendedQuantity', 'recommended_quantity', 'recommendedQty', 'orderQuantity')),
    buyBy: str(pick(r, 'recommendedPurchaseDate', 'recommended_purchase_date', 'buyBy', 'orderBy')) || null,
    raps: num(pick(r, 'rapsScore', 'raps_score', 'raps')),
    explanation: explanation(pick(r, 'explanation', 'reasons', 'rationale', 'warnings')),
  };
}

async function getJson(url: string, signal: AbortSignal): Promise<unknown> {
  try {
    return await request<unknown>(url, { signal });
  } catch (error) {
    if (!(error instanceof ApiError)) throw error;
    const message = error.status === 401 ? 'Your session has ended. Sign in again to see procurement recommendations.'
      : error.status === 403 ? 'Only owners and managers can see procurement recommendations.'
      : error.status === 404 ? 'This endpoint or product was not found. The procurement backend may not be built yet.'
      : error.status === 503 ? 'The forecasting service is not available right now. Try again in a few minutes.'
      : null;
    if (message) throw new ApiError(error.status, message);
    throw error;
  }
}

export async function fetchRecommendations(storeId: number, signal: AbortSignal): Promise<Rec[]> {
  const body = await getJson(`/api/stores/${storeId}/procurement/recommendations`, signal);
  const list = Array.isArray(body) ? body : isObj(body) ? pick(body, 'items', 'recommendations') : undefined;
  if (!Array.isArray(list)) return shape('a list');
  return list.filter(isObj).map(rec);
}

export async function fetchDetail(storeId: number, productId: number, signal: AbortSignal): Promise<Detail> {
  const body = await getJson(`/api/stores/${storeId}/procurement/recommendations/${productId}`, signal);
  if (!isObj(body)) return shape('a product');
  return {
    ...rec(body),
    salesHistory: series(pick(body, 'salesHistory', 'sales_history', 'history', 'demandHistory', 'demand_history'), 'sales history'),
    demandForecast: series(pick(body, 'demandForecast', 'demand_forecast', 'forecast'), 'demand forecast'),
    priceHistory: series(pick(body, 'priceHistory', 'price_history', 'marketPriceHistory', 'market_price_history'), 'price history'),
    priceForecast: series(pick(body, 'priceForecast', 'price_forecast'), 'price forecast'),
  };
}
