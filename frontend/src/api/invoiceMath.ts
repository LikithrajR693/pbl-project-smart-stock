/**
 * Preview arithmetic for the billing screen. The SERVER is the source of truth: it recalculates
 * every amount (see backend InvoiceCalculator) and adds the store's tax. This mirrors that
 * calculator's rules (integer cents, HALF_UP) so the preview matches what the server will store,
 * apart from tax, which the client does not know.
 *
 * All amounts here are integers in the smallest unit (paise); quantities are integer thousandths.
 */
export const MAX_PAISE = 99_999_999_999_999; // DECIMAL(14,2) limit

const MONEY = /^\d{1,10}(\.\d{1,2})?$/;
const QTY = /^\d{1,11}(\.\d{1,3})?$/;
const PERCENT = /^\d{1,3}(\.\d{1,2})?$/;

export function parseMoney(s: string): number | null {
  const t = s.trim();
  if (!MONEY.test(t)) return null;
  const [w, f = ""] = t.split(".");
  return Number(w) * 100 + Number(f.padEnd(2, "0"));
}

export function parseQty(s: string): number | null {
  const t = s.trim();
  if (!QTY.test(t)) return null;
  const [w, f = ""] = t.split(".");
  const milli = Number(w) * 1000 + Number(f.padEnd(3, "0"));
  return milli > 0 ? milli : null;
}

/** Percent with up to 2 decimals, returned as hundredths of a percent (12.5 -> 1250). */
export function parsePercentHundredths(s: string): number | null {
  const t = s.trim();
  if (!PERCENT.test(t)) return null;
  const [w, f = ""] = t.split(".");
  const h = Number(w) * 100 + Number(f.padEnd(2, "0"));
  return h <= 10_000 ? h : null;
}

/** round(quantity x unitPrice) to whole paise, HALF_UP. Null if the result is unsafe/too large. */
export function lineGross(qtyMilli: number, pricePaise: number): number | null {
  const product = qtyMilli * pricePaise;
  if (!Number.isSafeInteger(product)) return null;
  const g = Math.floor((product + 500) / 1000);
  return g > MAX_PAISE ? null : g;
}

export function percentOf(amountPaise: number, hundredths: number): number {
  return Number((BigInt(amountPaise) * BigInt(hundredths) + 5000n) / 10_000n);
}

export const toDecimal = (paise: number) => paise / 100;
export const qtyToDecimal = (milli: number) => milli / 1000;

export interface PreviewLine { qtyMilli: number | null; pricePaise: number }
export interface Preview {
  subtotal: number;
  discount: number;
  /** subtotal - discount; the server adds tax on top of this */
  beforeTax: number;
  tooLarge: boolean;
}

export function preview(lines: PreviewLine[], discountPaise: number): Preview {
  let subtotal = 0;
  let tooLarge = false;
  for (const l of lines) {
    if (l.qtyMilli === null) continue;
    const g = lineGross(l.qtyMilli, l.pricePaise);
    if (g === null) { tooLarge = true; continue; }
    subtotal += g;
  }
  if (subtotal > MAX_PAISE) tooLarge = true;
  const discount = Math.min(discountPaise, subtotal);
  return { subtotal, discount, beforeTax: subtotal - discount, tooLarge };
}
