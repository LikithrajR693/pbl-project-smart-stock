import { useEffect, useState, type ReactNode } from 'react';
import { ApiError } from '../../api/stockApi';
import { fetchDetail, type Detail, type Rec } from './aiApi';
import {
  ErrorBox, Kind, KindLegend, Loading, PRIORITY_TEXT, SeriesChart, TREND_TEXT,
  buyLabel, fmtDate, money, n2, type K,
} from './shared';

type State = { status: 'loading' } | { status: 'error'; message: string } | { status: 'ready'; d: Detail };

export default function ForecastPage({ storeId, productId, currency, onBack, onOrder }: {
  storeId: number; productId: number; currency: string; onBack: () => void; onOrder?: (r: Rec) => void;
}) {
  const [state, setState] = useState<State>({ status: 'loading' });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const ctl = new AbortController();
    setState({ status: 'loading' });
    fetchDetail(storeId, productId, ctl.signal)
      .then((d) => setState({ status: 'ready', d }))
      .catch((e: Error) => {
        if (e.name === 'AbortError') return;
        setState({ status: 'error', message: e instanceof ApiError ? e.message : 'Something went wrong loading this product.' });
      });
    return () => ctl.abort();
  }, [storeId, productId, attempt]);

  return (
    <section className="ai" aria-label="Product forecast details">
      <button type="button" className="ai-back" onClick={onBack}>Back to procurement</button>
      {state.status === 'loading' && <Loading />}
      {state.status === 'error' && <ErrorBox message={state.message} onRetry={() => setAttempt((a) => a + 1)} />}
      {state.status === 'ready' && <Body d={state.d} currency={currency} onOrder={onOrder} />}
    </section>
  );
}

function Fact({ label, k, children, note }: { label: string; k: K; children: ReactNode; note?: string }) {
  return (
    <div className={`ai-fact fk-${k}`}>
      <p className="ai-fact-label">{label} <Kind k={k} /></p>
      <p className="ai-fact-value">{children}</p>
      {note && <p className="ai-fact-note">{note}</p>}
    </div>
  );
}

function Body({ d, currency, onOrder }: { d: Detail; currency: string; onOrder?: (r: Rec) => void }) {
  const horizon = d.horizonDays ? ` over ${d.horizonDays} days` : '';
  return (
    <>
      <header className="ai-head">
        <h1>{d.name}</h1>
        {d.priority && <span className={`ai-v v-calc pr pr-${d.priority}`}>{PRIORITY_TEXT[d.priority]} priority</span>}
        {onOrder && d.recommendedQty !== null && d.recommendedQty > 0 && (
          <button type="button" className="ai-primary" onClick={() => onOrder(d)}>Create purchase order</button>
        )}
      </header>
      <KindLegend />

      <section className="ai-facts" aria-label="Recommendation">
        <Fact label="In stock" k="obs">{n2(d.currentStock)} {d.unit}</Fact>
        <Fact label="Demand forecast" k="fc" note={d.forecastUnits === null ? 'Not enough sales history to forecast.' : undefined}>
          {d.forecastUnits === null ? '–' : `${n2(d.forecastUnits)} ${d.unit}${horizon}`}
        </Fact>
        <Fact label="Stockout estimate" k="calc" note={d.stockoutDate ? `Around ${fmtDate(d.stockoutDate)}` : undefined}>
          {d.stockoutDays === null ? '–' : d.stockoutDays <= 0 ? 'Out of stock' : `${n2(d.stockoutDays)} days`}
        </Fact>
        <Fact label="Current market price" k="obs" note={d.priceDate ? `Reported ${fmtDate(d.priceDate)}` : undefined}>
          {money(d.price, currency)}{d.priceUnit ? ` / ${d.priceUnit}` : ''}
        </Fact>
        <Fact label="Price trend" k="calc">
          {d.trend ? `${TREND_TEXT[d.trend]}${d.trendPercent !== null ? ` ${n2(d.trendPercent)}%` : ''}` : '–'}
        </Fact>
        <Fact label="Recommended quantity" k="calc">{d.recommendedQty === null ? '–' : `${n2(d.recommendedQty)} ${d.unit}`}</Fact>
        <Fact label="Recommended purchase time" k="calc" note={d.buyBy ? fmtDate(d.buyBy) : undefined}>{buyLabel(d.buyBy)}</Fact>
        <Fact label="RAPS score" k="calc">{d.raps === null ? '–' : n2(d.raps)}</Fact>
      </section>

      <div className="ai-grid">
        <section className="ai-card ai-wide">
          <h2>Demand: past sales and forecast</h2>
          <SeriesChart
            label={`Daily demand for ${d.name}`}
            observed={d.salesHistory}
            forecast={d.demandForecast}
            format={(n) => n2(n)}
            zero
            observedName="Units sold"
            forecastName="Forecast units"
            empty="No sales history or forecast for this product yet."
          />
        </section>
        <section className="ai-card ai-wide">
          <h2>Market price</h2>
          <SeriesChart
            label={`Market price for ${d.name}`}
            observed={d.priceHistory}
            forecast={d.priceForecast}
            format={(n) => money(n, currency)}
            observedName="Reported market price"
            forecastName="Forecast price"
            empty="No market price history for this product. Import prices to see the trend."
          />
        </section>
        <section className="ai-card ai-wide">
          <h2>Why this recommendation</h2>
          {d.explanation.length === 0
            ? <p className="ai-muted">The forecasting service did not send an explanation for this product.</p>
            : <ul className="ai-why">{d.explanation.map((e, i) => <li key={i}>{e}</li>)}</ul>}

        </section>
      </div>
    </>
  );
}
