import { useEffect, useRef, useState } from "react";
import { Link, NavLink, Outlet, useLocation } from "react-router-dom";
import { Icon, findNavItem, visibleSections, type LayoutUser } from "./navigation";
import "./layout.css";

export interface AppLayoutProps {
  /** Signed-in user. Auth wiring comes later; nothing is hardcoded here. */
  user?: LayoutUser | null;
  storeName?: string;
  onSignOut?: () => void;
}

function initials(user?: LayoutUser | null): string {
  const source = (user?.name || user?.email || "").trim();
  if (!source) return "?";
  const parts = source.split(/[\s@._-]+/).filter(Boolean);
  return ((parts[0]?.[0] ?? "") + (parts.length > 1 ? parts[1][0] : "")).toUpperCase() || "?";
}

function roleLabel(role: string): string {
  return role.charAt(0) + role.slice(1).toLowerCase();
}

function ProfileMenu({ user, onSignOut }: { user?: LayoutUser | null; onSignOut?: () => void }) {
  const [open, setOpen] = useState(false);
  const wrapRef = useRef<HTMLDivElement>(null);
  const buttonRef = useRef<HTMLButtonElement>(null);
  const location = useLocation();

  useEffect(() => setOpen(false), [location.pathname]);

  useEffect(() => {
    if (!open) return;
    const onDown = (e: MouseEvent) => {
      if (wrapRef.current && !wrapRef.current.contains(e.target as Node)) setOpen(false);
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        setOpen(false);
        buttonRef.current?.focus();
      }
    };
    document.addEventListener("mousedown", onDown);
    document.addEventListener("keydown", onKey);
    return () => {
      document.removeEventListener("mousedown", onDown);
      document.removeEventListener("keydown", onKey);
    };
  }, [open]);

  return (
    <div className="ss-profile" ref={wrapRef}>
      <button
        ref={buttonRef}
        type="button"
        className="ss-profile__button"
        aria-haspopup="menu"
        aria-expanded={open}
        onClick={() => setOpen((v) => !v)}
      >
        <span className="ss-avatar" aria-hidden="true">{initials(user)}</span>
        <span className="ss-profile__text">
          <span className="ss-profile__name">{user?.name || "Not signed in"}</span>
          {user && <span className="ss-profile__role">{roleLabel(user.role)}</span>}
        </span>
        <Icon name="chevron" size={16} />
      </button>

      {open && (
        <div className="ss-menu" role="menu" aria-label="Account">
          <div className="ss-menu__header">
            <div className="ss-menu__name">{user?.name || "Not signed in"}</div>
            {user?.email && <div className="ss-menu__email">{user.email}</div>}
          </div>
          {user?.role === "OWNER" && (
            <Link to="/settings" role="menuitem" className="ss-menu__item">
              <Icon name="settings" size={18} /> Settings
            </Link>
          )}
          <button
            type="button"
            role="menuitem"
            className="ss-menu__item"
            disabled={!onSignOut}
            title={onSignOut ? undefined : "Sign-out is connected in a later step"}
            onClick={() => {
              setOpen(false);
              onSignOut?.();
            }}
          >
            <Icon name="logout" size={18} /> Sign out
          </button>
        </div>
      )}
    </div>
  );
}

export default function AppLayout({ user = null, storeName, onSignOut }: AppLayoutProps) {
  const [drawerOpen, setDrawerOpen] = useState(false);
  const location = useLocation();
  const menuButtonRef = useRef<HTMLButtonElement>(null);
  const closeButtonRef = useRef<HTMLButtonElement>(null);
  const wasOpen = useRef(false);

  const sections = visibleSections(user?.role);
  const current = findNavItem(location.pathname);
  const pageTitle = current?.label ?? "SmartStock";

  useEffect(() => setDrawerOpen(false), [location.pathname]);

  useEffect(() => {
    document.title = current ? `${current.label} · SmartStock` : "SmartStock";
  }, [current]);

  useEffect(() => {
    if (!drawerOpen) return;
    const onKey = (e: KeyboardEvent) => e.key === "Escape" && setDrawerOpen(false);
    document.addEventListener("keydown", onKey);
    const previous = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    return () => {
      document.removeEventListener("keydown", onKey);
      document.body.style.overflow = previous;
    };
  }, [drawerOpen]);

  useEffect(() => {
    if (drawerOpen) closeButtonRef.current?.focus();
    else if (wasOpen.current) menuButtonRef.current?.focus();
    wasOpen.current = drawerOpen;
  }, [drawerOpen]);

  return (
    <div className="ss-shell">
      <a href="#main-content" className="ss-skip">Skip to content</a>

      {drawerOpen && <div className="ss-overlay" onClick={() => setDrawerOpen(false)} aria-hidden="true" />}

      <aside className="ss-sidebar" data-open={drawerOpen} aria-label="Sidebar">
        <div className="ss-sidebar__top">
          <Link to="/dashboard" className="ss-brand">
            <span className="ss-brand__mark" aria-hidden="true">
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
                <path d="M21 16V8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73l7 4a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16z" />
                <path d="m9 12 2 2 4-4" />
              </svg>
            </span>
            <span className="ss-brand__name">SmartStock</span>
          </Link>
          <button
            ref={closeButtonRef}
            type="button"
            className="ss-icon-button ss-sidebar__close"
            aria-label="Close navigation"
            onClick={() => setDrawerOpen(false)}
          >
            <Icon name="close" />
          </button>
        </div>

        <nav className="ss-nav" aria-label="Main">
          {sections.map((section) => (
            <div className="ss-nav__section" key={section.title}>
              <div className="ss-nav__title">{section.title}</div>
              <ul className="ss-nav__list">
                {section.items.map((item) => (
                  <li key={item.path}>
                    <NavLink
                      to={item.path}
                      className={({ isActive }: { isActive: boolean }) =>
                        "ss-nav__link" + (isActive ? " is-active" : "")
                      }
                    >
                      <Icon name={item.icon} />
                      <span>{item.label}</span>
                    </NavLink>
                  </li>
                ))}
              </ul>
            </div>
          ))}
        </nav>

        <div className="ss-sidebar__footer">Decision support for small retail shops</div>
      </aside>

      <div className="ss-main">
        <header className="ss-header">
          <button
            ref={menuButtonRef}
            type="button"
            className="ss-icon-button ss-header__menu"
            aria-label="Open navigation"
            aria-expanded={drawerOpen}
            onClick={() => setDrawerOpen(true)}
          >
            <Icon name="menu" />
          </button>

          <h1 className="ss-header__title">{pageTitle}</h1>

          <div className="ss-header__spacer" />

          {storeName && (
            <span className="ss-store-chip" title="Current store">
              <Icon name="products" size={16} />
              <span>{storeName}</span>
            </span>
          )}

          <Link to="/alerts" className="ss-icon-button" aria-label="View alerts">
            <Icon name="alerts" />
          </Link>

          <ProfileMenu user={user} onSignOut={onSignOut} />
        </header>

        <main id="main-content" className="ss-content" tabIndex={-1}>
          <div className="ss-container">
            <Outlet />
          </div>
        </main>
      </div>
    </div>
  );
}
