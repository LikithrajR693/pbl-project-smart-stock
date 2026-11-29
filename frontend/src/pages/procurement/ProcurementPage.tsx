import { useEffect, useState } from 'react';
import { useStoreContext } from '../../api/stockApi';
import { ApiError } from '../../api/stockApi';
import { fetchRecommendations, type Priority, type Rec } from './aiApi';
import ForecastPage from './ForecastPage';
import { ErrorBox, Kind, KindLegend, Loading, PRIORITY_TEXT, TREND_TEXT, V, buyLabel, fmtDate, money, n2, type K } from './shared';

const ORDER: Priority[] = ['CRITICAL', 'HIGH', 'MEDIUM', 'LOW'];

type State = { status: 'loading' } | { status: 'error'; message: string } | { status: 'ready'; items: Rec[] };

/** Procurement priorities for the selected store. Product details open inside the page. */
export default function ProcurementPage() {
  const { storeId, currency = 'INR' } = useStoreContext();
  const [selected, setSelected] = useState<number | null>(null);
  if (storeId === null) {
    return <section className="ai" aria-labelledby="procurement-heading">
      <header className="ai-head"><h1 id="procurement-heading">Procurement</h1></header>
      <div className="ai-error" role="alert"><p>Select a store to view procurement recommendations.</p></div>
    </section>;
  }
  if (selected !== null) {
    return <ForecastPage storeId={storeId} productId={selected} currency={currency} onBack={() => setSelected(null)} />;
  }
  return <List storeId={storeId} currency={currency} onOpen={setSelected} />;
}

function List({ storeId, currency, onOpen }: { storeId: number; currency: string; onOpen: (id: number) => void }) {
  const [state, setState] = useState<State>({ status: 'loading' });
  const [attempt, setAttempt] = useState(0);
  const [filter, setFilter] = useState<Priority | 'ALL'>('ALL');

  useEffect(() => {
    const ctl = new AbortController();
    setState({ status: 'loading' });
    fetchRecommendations(storeId, ctl.signal)
      .then((items) => setState({ status: 'ready', items }))
      .catch((e: Error) => {
        if (e.name === 'AbortError') return;
        setState({ status: 'error', message: e instanceof ApiError ? e.message : 'Something went wrong loading recommendations.' });
      });
    return () => ctl.abort();
  }, [storeId, attempt]);

  return (
    <section className="ai" aria-labelledby="procurement-heading">
      <header className="ai-head">
        <h1 id="procurement-heading">Procurement</h1>
        <p className="ai-sub">Rule-based reorder estimates from recent confirmed sales and recorded stock.</p>
      </header>
      <KindLegend />

      {state.status === 'loading' && <Loading />}
      {state.status === 'error' && <ErrorBox message={state.message} onRetry={() => setAttempt((a) => a + 1)} />}
      {state.status === 'ready' && state.items.length === 0 && (
        <div className="ai-empty">
          <h2>No purchase recommendations</h2>
          <p>No active products currently need reordering. Recommendations use recent sales and minimum-stock levels.</p>
        </div>
      )}
      {state.status === 'ready' && state.items.length > 0 && (
        <>
          <div className="ai-filter" role="group" aria-label="Filter by priority">
            {(['ALL', ...ORDER] as const).map((p) => (
              <button key={p} type="button" aria-pressed={filter === p} onClick={() => setFilter(p)}>
                {p === 'ALL' ? `All (${state.items.length})` : `${PRIORITY_TEXT[p]} (${state.items.filter((i) => i.priority === p).length})`}
              </button>
            ))}
          </div>
          <Table items={state.items.filter((i) => filter === 'ALL' || i.priority === filter)} currency={currency} onOpen={onOpen} />
        </>
      )}
    </section>
  );
}

const Th = ({ children, k, num }: { children: string; k: K; num?: boolean }) => (
  <th scope="col" className={num ? 'ai-num' : undefined}>{children}<br /><Kind k={k} /></th>
);

function Table({ items, currency, onOpen }: { items: Rec[]; currency: string; onOpen: (id: number) => void }) {
  if (!items.length) return <p className="ai-muted">No products at this priority.</p>;
  return (
    <div className="ai-scroll">
      <table className="ai-table ai-proc">
        <thead>
          <tr>
            <Th k="calc">Priority</Th>
            <th scope="col">Product</th>
            <Th k="obs" num>In stock</Th>
            <Th k="fc" num>Demand forecast</Th>
            <Th k="calc" num>Stockout in</Th>
            <Th k="obs" num>Market price</Th>
            <Th k="calc">Price trend</Th>
            <Th k="calc" num>Order quantity</Th>
            <Th k="calc">Order by</Th>
            <Th k="calc" num>RAPS score</Th>
          </tr>
        </thead>
        <tbody>
          {items.map((r) => (
            <tr key={r.productId}>
              <td>{r.priority ? <span className={`ai-v v-calc pr pr-${r.priority}`}>{PRIORITY_TEXT[r.priority]}</span> : '–'}</td>
              <td><button type="button" className="ai-link" onClick={() => onOpen(r.productId)}>{r.name}</button></td>
              <td className="ai-num">{n2(r.currentStock)} {r.unit}</td>
              <td className="ai-num">
                {r.forecastUnits === null ? '–' : <V k="fc">{n2(r.forecastUnits)} {r.unit}{r.horizonDays ? ` / ${r.horizonDays} d` : ''}</V>}
              </td>
              <td className="ai-num">
                {r.stockoutDays === null ? '–' : <V k="calc">{r.stockoutDays <= 0 ? 'Out of stock' : `${n2(r.stockoutDays)} days`}</V>}
              </td>
              <td className="ai-num">{money(r.price, currency)}{r.priceUnit ? ` / ${r.priceUnit}` : ''}{r.priceDate ? <small> {fmtDate(r.priceDate)}</small> : null}</td>
              <td>{r.trend ? <V k="calc">{TREND_TEXT[r.trend]}{r.trendPercent !== null ? ` ${n2(r.trendPercent)}%` : ''}</V> : '–'}</td>
              <td className="ai-num">{r.recommendedQty === null ? '–' : <V k="calc">{n2(r.recommendedQty)} {r.unit}</V>}</td>
              <td>{r.buyBy ? <V k="calc">{buyLabel(r.buyBy)}</V> : '–'}</td>
              <td className="ai-num">{r.raps === null ? '–' : <V k="calc">{n2(r.raps)}</V>}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
