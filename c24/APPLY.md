# Prompt 24 — Billing and purchases interface

Copy `src/` into `frontend/src/` (the latest scaffold in the repo is `c23/frontend`). Then make these 2 edits.

## 1. `src/api/stockApi.ts` — let `request` send extra headers (needed for `Idempotency-Key`)

```diff
-async function request<T>(
-  path: string,
-  opts: { method?: string; body?: unknown; signal?: AbortSignal } = {},
+export async function request<T>(
+  path: string,
+  opts: { method?: string; body?: unknown; signal?: AbortSignal; headers?: Record<string, string> } = {},
 ): Promise<T> {
   const method = opts.method ?? "GET";
-  const headers: Record<string, string> = { Accept: "application/json" };
+  const headers: Record<string, string> = { Accept: "application/json", ...(opts.headers ?? {}) };
```

## 2. `src/App.tsx` — mount the real pages

```diff
 import InventoryPage from "./pages/InventoryPage";
 import ProductsPage from "./pages/ProductsPage";
+import BillingPage from "./pages/BillingPage";
+import PurchasesPage from "./pages/PurchasesPage";
@@ placeholderPages
-  { path: "billing", title: "Billing" },
-  { path: "purchases", title: "Purchases" },
@@ routes (above the placeholderPages.map)
           <Route path="inventory" element={<InventoryPage />} />
+          <Route path="billing" element={<BillingPage />} />
+          <Route path="purchases" element={<PurchasesPage />} />
```

## What is verified, what is not

| Item | Status |
|---|---|
| Request/response field names | From the real Java records (`BillingDtos`, `PurchasingDtos`, `ProductDtos`, `InventoryDtos`) |
| Money math (`invoiceMath.ts`) | Tested: unit cases + 200,000 random cases against a BigInt reference. Mirrors `InvoiceCalculator` rounding (HALF_UP, cents) |
| Types | `tsc --strict --noUnusedLocals` clean, but against a stub of React/`stockApi` (no npm in my sandbox). Run `npm run build` to confirm |
| URL paths | **Assumed** — all in the `PATH` table at the top of `tradeApi.ts` |
| Backend | **`BillingController`, `SupplierController`, `PurchaseController` and the auth/security module do not exist in the repo yet** (HANDOFF: Prompt 10 b2, 11 b2–3, 7 b2–4). Nothing was run against a live server |

## Behaviour notes

- Billing never sends prices, totals or tax; the server decides them. The cart shows subtotal, discount and **total before tax**; the **final total (with tax)** appears on the invoice confirmation, because the store's tax rate is not exposed by any DTO.
- Bill-level discount: amount or percent (percent is converted to an amount, rounded like the server).
- `Idempotency-Key`: one key per logical submission; a retry of the same payload reuses it (safe after a lost response), a changed payload gets a new key. `duplicate=true` is shown as a banner.
- Billing: all roles. Purchases: OWNER/MANAGER view and receive, OWNER creates (UI convenience; backend enforces).
- Goods receipt: partial deliveries supported; quantity above the remaining amount is blocked client-side (server also rejects).
- Not built (no backend support yet): placing a DRAFT order, cancelling an order, editing an order, invoice cancellation.
