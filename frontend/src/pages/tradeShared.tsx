import { useEffect, useRef, useState, type ReactNode } from "react";
import "./pages.css";
import "./trade.css";

export function useDebounced<T>(value: T, ms: number): T {
  const [v, setV] = useState(value);
  useEffect(() => {
    const t = setTimeout(() => setV(value), ms);
    return () => clearTimeout(t);
  }, [value, ms]);
  return v;
}

/** Auto-clearing success message. */
export function useNotice(ms = 7000) {
  const [notice, setNotice] = useState<string | null>(null);
  useEffect(() => {
    if (!notice) return;
    const t = setTimeout(() => setNotice(null), ms);
    return () => clearTimeout(t);
  }, [notice, ms]);
  return [notice, setNotice] as const;
}

interface ModalProps {
  title: string;
  onClose: () => void;
  /** While busy (a request is running) the dialog cannot be closed. */
  busy?: boolean;
  wide?: boolean;
  printable?: boolean;
  children: ReactNode;
}

/** Accessible modal: labelled, Escape closes, Tab is trapped, focus returns to the opener. */
export function Modal({ title, onClose, busy = false, wide = false, printable = false, children }: ModalProps) {
  const ref = useRef<HTMLDivElement>(null);
  const opener = useRef<Element | null>(document.activeElement);
  const busyRef = useRef(busy);
  busyRef.current = busy;
  const closeRef = useRef(onClose);
  closeRef.current = onClose;
  const titleId = useRef(`modal-${Math.random().toString(36).slice(2)}`).current;

  useEffect(() => {
    const el = opener.current as HTMLElement | null;
    ref.current?.querySelector<HTMLElement>("[data-autofocus],input,select,textarea,button")?.focus();
    return () => el?.focus?.();
  }, []);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape" && !busyRef.current) { closeRef.current(); return; }
      if (e.key !== "Tab" || !ref.current) return;
      const f = Array.from(ref.current.querySelectorAll<HTMLElement>(
        'a[href],button:not([disabled]),input:not([disabled]),select:not([disabled]),textarea:not([disabled])'));
      if (!f.length) return;
      const first = f[0], last = f[f.length - 1], active = document.activeElement;
      if (!ref.current.contains(active)) { e.preventDefault(); first.focus(); }
      else if (e.shiftKey && active === first) { e.preventDefault(); last.focus(); }
      else if (!e.shiftKey && active === last) { e.preventDefault(); first.focus(); }
    };
    document.addEventListener("keydown", onKey);
    return () => document.removeEventListener("keydown", onKey);
  }, []);

  return (
    <div className="ss-backdrop" onMouseDown={(e) => { if (e.target === e.currentTarget && !busy) onClose(); }}>
      <div
        ref={ref} role="dialog" aria-modal="true" aria-labelledby={titleId}
        className={"ss-dialog" + (wide ? " ss-dialog--wide" : "") + (printable ? " ss-print-area" : "")}
      >
        <div className="ss-dialog__head">
          <h2 id={titleId}>{title}</h2>
          <button type="button" className="ss-btn ss-btn--ghost" onClick={onClose} disabled={busy} aria-label="Close dialog">✕</button>
        </div>
        {children}
      </div>
    </div>
  );
}
