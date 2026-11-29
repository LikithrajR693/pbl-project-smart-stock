import { useEffect, useState } from 'react';
import type { ReactNode } from 'react';
import { useStoreContext } from '../api/stockApi';
import { ApiError, fetchDashboard, type AlertItem, type Dashboard, type ProductRow } from '../api/dashboardApi';
import './dashboard.css';

const qty = new Intl.NumberFormat('en-IN', { maximumFractionDigits: 3 });
const count = (n: number | null) => (n === null ? '–' : qty.format(n));
const money = (n: number | null, currency: string, maximumFractionDigits: number) =>
  n === null ? '–' : new Intl.NumberFormat('en-IN', { style: 'currency', currency, maximumFractionDigits }).format(n);

type State =
  | { status: 'loading' }
  | { status: 'error'; message: string }
  | { status: 'ready'; data: Dashboard };

const WINDOWS = [7, 30, 90];

export default function DashboardPage() {
  const { storeId, currency = 'INR' } = useStoreContext();
  const [days, setDays] = useState(30);
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<State>({ status: 'loading' });

  useEffect(() => {
    if (storeId === null) {
      setState({ status: 'error', message: 'Select a store to view its dashboard.' });
      return;
    }
    const ctl = new AbortController();
    setState({ status: 'loading' });
    fetchDashboard(storeId, days, 8, ctl.signal)
      .then((data) => setState({ status: 'ready', data }))
      .catch((e: Error) => {
        if (e.name === 'AbortError') return;
        setState({ status: 'error', message: e instanceof ApiError ? e.message : 'Something went wrong loading the dashboard.' });
      });
    return () => ctl.abort();
  }, [storeId, days, attempt]);

  return (
    <section className="ssd" aria-labelledby="dashboard-heading">
      <header className="ssd-head">
        <h1 id="dashboard-heading">Dashboard</h1>
        <div className="ssd-window" role="group" aria-label="Period for product figures">
          {WINDOWS.map((d) => (
            <button key={d} type="button" aria-pressed={d === days} onClick={() => setDays(d)}>
              Last {d} days
            </button>
          ))}
        </div>
      </header>

      {state.status === 'loading' && <Loading />}
      {state.status === 'error' && (
        <div className="ssd-error" role="alert">
          <p>{state.message}</p>
          <button type="button" onClick={() => setAttempt((a) => a + 1)}>Try again</button>
        </div>
      )}
      {state.status === 'ready' && <Content d={state.data} days={days} currency={state.data.currency ?? currency} />}
    </section>
  );
}

function Loading() {
  return (
    <div aria-busy="true" aria-live="polite">
      <p className="ssd-sr">Loading dashboard</p>
      <div className="ssd-kpis">
        {[0, 1, 2, 3].map((i) => <div key={i} className="ssd-skel ssd-skel-kpi" />)}
      </div>
      <div className="ssd-grid">
        {[0, 1, 2, 3].map((i) => <div key={i} className="ssd-skel ssd-skel-card" />)}
      </div>
    </div>
  );
}

function Content({ d, days, currency }: { d: Dashboard; days: number; currency: string }) {
  const money0 = (n: number | null) => money(n, currency, 0);
  const money2 = (n: number | null) => money(n, currency, 2);

  if (d.totalProducts === 0) {
    return (
      <div className="ssd-empty">
        <h2>No products yet</h2>
        <p>Add your first product and record a sale. Sales, profit and stock alerts appear here once there is data.</p>
      </div>
    );
  }
  const noSalesEver =
    !d.bestSelling?.length && !d.highestProfit?.length && !d.lossMaking?.length && !(d.sales?.invoices);

  const profitChart = [...(d.highestProfit ?? []), ...(d.lossMaking ?? [])]
    .filter((p) => p.profit !== null)
    .map((p) => ({ label: p.name, value: p.profit as number }));
  const salesChart = (d.bestSelling ?? []).flatMap((p) => {
    if (p.revenue !== null) return [{ label: p.name, value: p.revenue, fmt: money0 }];
    return p.units === null ? [] : [{ label: p.name, value: p.units, fmt: count }];
  });

  return (
    <>
      <section className="ssd-kpis" aria-label="Key figures">
        <Kpi label="Active products" value={count(d.totalProducts)} />
        {d.sales && <Kpi label="Sales today" value={money0(d.sales.revenue)} note={d.sales.invoices === null ? undefined : `${count(d.sales.invoices)} invoices, after discounts, excluding tax`} />}
        {d.profit && <Kpi label="Gross profit today" value={money0(d.profit.gross)} tone={d.profit.gross !== null && d.profit.gross < 0 ? 'bad' : undefined} note={d.profit.marginPercent === null ? undefined : `${qty.format(d.profit.marginPercent)}% margin`} />}
        {d.inventoryValue !== null && <Kpi label="Inventory value" value={money0(d.inventoryValue)} note="Stock at purchase cost" />}
        {d.alerts && <Kpi label="Stock alerts" value={count(d.alerts.length)} tone={d.alerts.some((a) => a.level === 'CRITICAL') ? 'bad' : undefined} note={`${d.alerts.filter((a) => a.level === 'CRITICAL').length} critical`} />}
      </section>

      {noSalesEver && (
        <p className="ssd-note">No sales in the last {days} days. Product rankings and charts fill in after the first invoices.</p>
      )}

      <div className="ssd-grid">
        {d.alerts && <Card title="Stock alerts"><Alerts items={d.alerts} /></Card>}
        {d.bestSelling && <Card title={`Top products, last ${days} days`}><Products rows={d.bestSelling} empty={`No sales in the last ${days} days.`} currency={currency} /></Card>}
        {d.lossMaking && <Card title="Loss-making products"><Products rows={d.lossMaking} loss empty="No product is losing money in this period." currency={currency} /></Card>}
        {d.highestProfit && <Card title="Most profitable products"><Products rows={d.highestProfit} empty="No profitable products in this period yet." currency={currency} /></Card>}
        {d.bestSelling && (
          <Card title="Sales by product" wide>
            <Bars items={salesChart} empty={`No sales in the last ${days} days.`} />
          </Card>
        )}
        {(d.highestProfit || d.lossMaking) && (
          <Card title="Product profitability" wide>
            <Bars items={profitChart.map((i) => ({ ...i, fmt: money0 }))} diverging empty="No profit or loss to chart for this period." />
          </Card>
        )}
      </div>
    </>
  );
}

function Kpi({ label, value, note, tone }: { label: string; value: string; note?: string; tone?: 'bad' }) {
  return (
    <div className={`ssd-kpi${tone ? ' is-bad' : ''}`}>
      <p className="ssd-kpi-label">{label}</p>
      <p className="ssd-kpi-value">{value}</p>
      {note && <p className="ssd-kpi-note">{note}</p>}
    </div>
  );
}

function Card({ title, wide, children }: { title: string; wide?: boolean; children: ReactNode }) {
  return (
    <section className={`ssd-card${wide ? ' is-wide' : ''}`}>
      <h2>{title}</h2>
      {children}
    </section>
  );
}

function Alerts({ items }: { items: AlertItem[] }) {
  if (!items.length) return <p className="ssd-muted">Nothing needs restocking right now.</p>;
  return (
    <ul className="ssd-list">
      {items.map((a, i) => (
        <li key={`${a.productId ?? a.name}-${i}`}>
          <span className={`ssd-tag ${a.level === 'CRITICAL' ? 'is-crit' : 'is-low'}`}>{a.level === 'CRITICAL' ? 'Critical' : 'Low'}</span>
          <span className="ssd-name">{a.name}</span>
          <span className="ssd-num">{a.quantity === null ? '–' : `${count(a.quantity)} left`}</span>
        </li>
      ))}
    </ul>
  );
}

function Products({ rows, empty, loss, currency }: { rows: ProductRow[]; empty: string; loss?: boolean; currency: string }) {
  if (!rows.length) return <p className="ssd-muted">{empty}</p>;
  return (
    <table className="ssd-table">
      <thead>
        <tr><th scope="col">Product</th><th scope="col" className="ssd-num">Units</th><th scope="col" className="ssd-num">Sales</th><th scope="col" className="ssd-num">Profit</th></tr>
      </thead>
      <tbody>
        {rows.map((r, i) => (
          <tr key={`${r.productId ?? r.name}-${i}`}>
            <td className="ssd-name">{r.name}</td>
            <td className="ssd-num">{count(r.units)}</td>
            <td className="ssd-num">{money(r.revenue, currency, 2)}</td>
            <td className={`ssd-num ${loss || (r.profit ?? 0) < 0 ? 'is-neg' : 'is-pos'}`}>{money(r.profit, currency, 2)}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

interface Bar { label: string; value: number; fmt?: (n: number | null) => string }

function Bars({ items, diverging, empty }: { items: Bar[]; diverging?: boolean; empty: string }) {
  if (!items.length) return <p className="ssd-muted">{empty}</p>;
  const max = Math.max(...items.map((i) => Math.abs(i.value)), 1);
  return (
    <ul className="ssd-bars">
      {items.map((b, i) => {
        const pct = (Math.abs(b.value) / max) * (diverging ? 50 : 100);
        const neg = b.value < 0;
        const style = diverging
          ? neg ? { right: '50%', width: `${pct}%` } : { left: '50%', width: `${pct}%` }
          : { left: 0, width: `${pct}%` };
        return (
          <li key={`${b.label}-${i}`}>
            <span className="ssd-name">{b.label}</span>
            <span className={`ssd-track${diverging ? ' is-div' : ''}`} aria-hidden="true">
              <span className={`ssd-bar${neg ? ' is-neg' : ''}`} style={style} />
            </span>
            <span className={`ssd-num ${neg ? 'is-neg' : ''}`}>{(b.fmt ?? money0)(b.value)}</span>
          </li>
        );
      })}
    </ul>
  );
}
