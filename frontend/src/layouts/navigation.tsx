import type { ReactNode } from "react";

export type StoreRole = "OWNER" | "MANAGER" | "CASHIER";

export interface LayoutUser {
  name: string;
  email: string;
  role: StoreRole;
}

export type IconName =
  | "dashboard" | "alerts" | "products" | "inventory" | "billing" | "purchases"
  | "suppliers" | "analytics" | "ai" | "market" | "procurement" | "settings"
  | "menu" | "close" | "chevron" | "logout" | "user";

export interface NavItem {
  label: string;
  path: string;
  icon: IconName;
  /** Roles that see this entry. UI convenience only: the backend enforces real access. */
  roles: StoreRole[];
}

export interface NavSection {
  title: string;
  items: NavItem[];
}

const ALL: StoreRole[] = ["OWNER", "MANAGER", "CASHIER"];
const STAFF: StoreRole[] = ["OWNER", "MANAGER"];

export const NAV_SECTIONS: NavSection[] = [
  {
    title: "Overview",
    items: [
      { label: "Dashboard", path: "/dashboard", icon: "dashboard", roles: ALL },
      { label: "Alerts", path: "/alerts", icon: "alerts", roles: ALL },
    ],
  },
  {
    title: "Operations",
    items: [
      { label: "Products", path: "/products", icon: "products", roles: ALL },
      { label: "Inventory", path: "/inventory", icon: "inventory", roles: ALL },
      { label: "Billing", path: "/billing", icon: "billing", roles: ALL },
      { label: "Purchases", path: "/purchases", icon: "purchases", roles: STAFF },
      { label: "Suppliers", path: "/suppliers", icon: "suppliers", roles: STAFF },
    ],
  },
  {
    title: "Intelligence",
    items: [
      { label: "Analytics", path: "/analytics", icon: "analytics", roles: ["OWNER"] },
      { label: "AI Predictions", path: "/ai-predictions", icon: "ai", roles: STAFF },
      { label: "Market Intelligence", path: "/market-intelligence", icon: "market", roles: STAFF },
      { label: "Procurement Recommendations", path: "/procurement", icon: "procurement", roles: STAFF },
    ],
  },
  {
    title: "System",
    items: [{ label: "Settings", path: "/settings", icon: "settings", roles: ["OWNER"] }],
  },
];

/** Sections visible to a role. With no user (not signed in yet / development), everything is shown. */
export function visibleSections(role?: StoreRole): NavSection[] {
  return NAV_SECTIONS.map((s) => ({
    ...s,
    items: s.items.filter((i) => !role || i.roles.includes(role)),
  })).filter((s) => s.items.length > 0);
}

export function findNavItem(pathname: string): NavItem | undefined {
  const all = NAV_SECTIONS.flatMap((s) => s.items);
  return all.find((i) => pathname === i.path || pathname.startsWith(i.path + "/"));
}

const PATHS: Record<IconName, ReactNode> = {
  dashboard: (<><rect x="3" y="3" width="7" height="7" /><rect x="14" y="3" width="7" height="7" /><rect x="14" y="14" width="7" height="7" /><rect x="3" y="14" width="7" height="7" /></>),
  alerts: (<><path d="M18 8A6 6 0 0 0 6 8c0 7-3 9-3 9h18s-3-2-3-9" /><path d="M13.73 21a2 2 0 0 1-3.46 0" /></>),
  products: (<><path d="M21 16V8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73l7 4a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16z" /><path d="M3.27 6.96 12 12.01l8.73-5.05" /><path d="M12 22.08V12" /></>),
  inventory: (<><path d="M12 2 2 7l10 5 10-5-10-5z" /><path d="m2 17 10 5 10-5" /><path d="m2 12 10 5 10-5" /></>),
  billing: (<><path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" /><path d="M14 2v6h6" /><path d="M16 13H8" /><path d="M16 17H8" /></>),
  purchases: (<><circle cx="9" cy="21" r="1" /><circle cx="20" cy="21" r="1" /><path d="M1 1h4l2.68 13.39a2 2 0 0 0 2 1.61h9.72a2 2 0 0 0 2-1.61L23 6H6" /></>),
  suppliers: (<><path d="M1 3h15v13H1z" /><path d="M16 8h4l3 3v5h-7V8z" /><circle cx="5.5" cy="18.5" r="2.5" /><circle cx="18.5" cy="18.5" r="2.5" /></>),
  analytics: (<><path d="M18 20V10" /><path d="M12 20V4" /><path d="M6 20v-6" /></>),
  ai: (<><path d="m12 3 1.9 5.1L19 10l-5.1 1.9L12 17l-1.9-5.1L5 10l5.1-1.9z" /><path d="m19 15 .8 2.2L22 18l-2.2.8L19 21l-.8-2.2L16 18l2.2-.8z" /></>),
  market: (<><path d="m23 6-9.5 9.5-5-5L1 18" /><path d="M17 6h6v6" /></>),
  procurement: (<><path d="M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2" /><rect x="8" y="2" width="8" height="4" rx="1" /><path d="m9 14 2 2 4-4" /></>),
  settings: (<><path d="M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M1 14h6M9 8h6M17 16h6" /></>),
  menu: (<><path d="M3 6h18M3 12h18M3 18h18" /></>),
  close: (<><path d="M18 6 6 18M6 6l12 12" /></>),
  chevron: (<><path d="m6 9 6 6 6-6" /></>),
  logout: (<><path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4" /><path d="m16 17 5-5-5-5" /><path d="M21 12H9" /></>),
  user: (<><path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2" /><circle cx="12" cy="7" r="4" /></>),
};

export function Icon({ name, size = 20 }: { name: IconName; size?: number }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={1.8}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      focusable="false"
    >
      {PATHS[name]}
    </svg>
  );
}
