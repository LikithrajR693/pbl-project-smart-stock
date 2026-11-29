import { Navigate, Route, Routes } from "react-router-dom";
import AppLayout from "./layouts/AppLayout";

const pages = [
  { path: "dashboard", title: "Dashboard" },
  { path: "alerts", title: "Alerts" },
  { path: "products", title: "Products" },
  { path: "inventory", title: "Inventory" },
  { path: "billing", title: "Billing" },
  { path: "purchases", title: "Purchases" },
  { path: "suppliers", title: "Suppliers" },
  { path: "analytics", title: "Analytics" },
  { path: "ai-predictions", title: "AI Predictions" },
  { path: "market-intelligence", title: "Market Intelligence" },
  { path: "procurement", title: "Procurement Recommendations" },
  { path: "settings", title: "Settings" },
] as const;

function PlaceholderPage({ title }: { title: string }) {
  return (
    <section className="page-card" aria-labelledby="page-heading">
      <p className="page-card__eyebrow">SmartStock workspace</p>
      <h2 id="page-heading">{title}</h2>
      <p>This section is ready for its feature workflow.</p>
    </section>
  );
}

function NotFoundPage() {
  return (
    <section className="page-card" aria-labelledby="page-heading">
      <p className="page-card__eyebrow">Page not found</p>
      <h2 id="page-heading">We couldn’t find that page</h2>
      <p>Use the navigation menu to open a SmartStock section.</p>
    </section>
  );
}

export default function App() {
  return (
    <Routes>
      <Route element={<AppLayout user={null} />}>
        <Route index element={<Navigate to="/dashboard" replace />} />
        {pages.map(({ path, title }) => (
          <Route key={path} path={path} element={<PlaceholderPage title={title} />} />
        ))}
        <Route path="*" element={<NotFoundPage />} />
      </Route>
    </Routes>
  );
}
