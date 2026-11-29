import { Navigate, Route, Routes } from "react-router-dom";
import { StoreContext, type StoreContextValue } from "./api/stockApi";
import AppLayout from "./layouts/AppLayout";
import InventoryPage from "./pages/InventoryPage";
import ProductsPage from "./pages/ProductsPage";
import BillingPage from "./pages/BillingPage";
import PurchasesPage from "./pages/PurchasesPage";
import DashboardPage from "./pages/DashboardPage";
import ProcurementPage from "./pages/procurement/ProcurementPage";

const placeholderPages = [
  { path: "alerts", title: "Alerts" },
  { path: "suppliers", title: "Suppliers" },
  { path: "analytics", title: "Analytics" },
  { path: "ai-predictions", title: "AI Predictions" },
  { path: "market-intelligence", title: "Market Intelligence" },
  { path: "settings", title: "Settings" },
] as const;

function storeContextFromEnvironment(): StoreContextValue {
  const rawId = Number(import.meta.env.VITE_STORE_ID);
  const role = import.meta.env.VITE_STORE_ROLE;
  const roles = ["OWNER", "MANAGER", "CASHIER"] as const;
  return {
    storeId: Number.isSafeInteger(rawId) && rawId > 0 ? rawId : null,
    role: roles.find((candidate) => candidate === role),
    currency: import.meta.env.VITE_CURRENCY || "INR",
  };
}

const storeContext = storeContextFromEnvironment();

function PlaceholderPage({ title }: { title: string }) {
  return (
    <section className="ss-state" aria-labelledby="page-heading">
      <strong id="page-heading">{title}</strong>
      <span>This section is ready for its feature workflow.</span>
    </section>
  );
}

function NotFoundPage() {
  return (
    <section className="ss-state" aria-labelledby="page-heading">
      <strong id="page-heading">Page not found</strong>
      <span>Use the navigation menu to open a SmartStock section.</span>
    </section>
  );
}

export default function App() {
  return (
    <StoreContext.Provider value={storeContext}>
      <Routes>
        <Route element={<AppLayout user={null} />}>
          <Route index element={<Navigate to="/dashboard" replace />} />
          <Route path="dashboard" element={<DashboardPage />} />
          <Route path="products" element={<ProductsPage />} />
          <Route path="inventory" element={<InventoryPage />} />
          <Route path="billing" element={<BillingPage />} />
          <Route path="purchases" element={<PurchasesPage />} />
          <Route path="procurement" element={<ProcurementPage />} />
          {placeholderPages.map(({ path, title }) => (
            <Route key={path} path={path} element={<PlaceholderPage title={title} />} />
          ))}
          <Route path="*" element={<NotFoundPage />} />
        </Route>
      </Routes>
    </StoreContext.Provider>
  );
}
