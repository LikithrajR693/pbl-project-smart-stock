import { useCallback, useEffect, useMemo, useState } from "react";
import { Navigate, Route, Routes } from "react-router-dom";
import { initializeSession, signOut, type AuthSession } from "./api/authApi";
import { StoreContext, type StoreContextValue } from "./api/stockApi";
import AppLayout from "./layouts/AppLayout";
import InventoryPage from "./pages/InventoryPage";
import ProductsPage from "./pages/ProductsPage";
import BillingPage from "./pages/BillingPage";
import PurchasesPage from "./pages/PurchasesPage";
import DashboardPage from "./pages/DashboardPage";
import ProcurementPage from "./pages/procurement/ProcurementPage";
import LoginPage from "./pages/LoginPage";
import {
  AlertsPage,
  AiPredictionsPage,
  AnalyticsPage,
  MarketIntelligencePage,
  SettingsPage,
  SuppliersPage,
} from "./pages/OperationsPages";

function NotFoundPage() {
  return (
    <section className="ss-state" aria-labelledby="page-heading">
      <strong id="page-heading">Page not found</strong>
      <span>Use the navigation menu to open a SmartStock section.</span>
    </section>
  );
}

export default function App() {
  const [session, setSession] = useState<AuthSession | null>(null);
  const [selectedStoreId, setSelectedStoreId] = useState<number | null>(null);
  const [loading, setLoading] = useState(true);
  const [connectionError, setConnectionError] = useState("");

  useEffect(() => {
    initializeSession()
      .then((current) => {
        setSession(current);
        setSelectedStoreId(current?.stores[0]?.id ?? null);
      })
      .catch(() => setConnectionError("Could not reach the backend. Start the Spring Boot server and check MySQL configuration."))
      .finally(() => setLoading(false));
  }, []);

  const store = session?.stores.find((candidate) => candidate.id === selectedStoreId) ?? null;
  const onStoreUpdated = useCallback((updated: { name: string; currency: string }) => {
    setSession((current) => current ? {
      ...current,
      stores: current.stores.map((candidate) => candidate.id === selectedStoreId
        ? { ...candidate, name: updated.name, currency: updated.currency }
        : candidate),
    } : current);
  }, [selectedStoreId]);
  const storeContext = useMemo<StoreContextValue>(() => ({
    storeId: store?.id ?? null,
    role: store?.role,
    currency: store?.currency || "INR",
    onStoreUpdated,
  }), [store, onStoreUpdated]);

  if (loading) {
    return <main className="ss-auth"><p role="status">Connecting to SmartStock…</p></main>;
  }
  if (!session) {
    return (
      <>
        {connectionError && <p className="ss-auth__connection" role="alert">{connectionError}</p>}
        <LoginPage onAuthenticated={(authenticated) => {
          setSession(authenticated);
          setSelectedStoreId(authenticated.stores[0]?.id ?? null);
          setConnectionError("");
        }} />
      </>
    );
  }
  if (!store && session.stores.length === 0) {
    return <main className="ss-auth"><p role="alert">This account has no active store. Contact your store owner.</p></main>;
  }

  return (
    <StoreContext.Provider value={storeContext}>
      <Routes>
        <Route element={<AppLayout
          user={store ? { name: session.fullName, email: session.email, role: store.role } : null}
          storeName={store?.name}
          onSignOut={() => { void signOut().finally(() => { setSession(null); setSelectedStoreId(null); }); }}
        />}>
          <Route index element={<Navigate to="/dashboard" replace />} />
          <Route path="dashboard" element={<DashboardPage />} />
          <Route path="products" element={<ProductsPage />} />
          <Route path="inventory" element={<InventoryPage />} />
          <Route path="billing" element={<BillingPage />} />
          <Route path="purchases" element={<PurchasesPage />} />
          <Route path="procurement" element={<ProcurementPage />} />
          <Route path="alerts" element={<AlertsPage />} />
          <Route path="suppliers" element={<SuppliersPage />} />
          <Route path="analytics" element={<AnalyticsPage />} />
          <Route path="ai-predictions" element={<AiPredictionsPage />} />
          <Route path="market-intelligence" element={<MarketIntelligencePage />} />
          <Route path="settings" element={<SettingsPage />} />
          <Route path="*" element={<NotFoundPage />} />
        </Route>
      </Routes>
    </StoreContext.Provider>
  );
}
