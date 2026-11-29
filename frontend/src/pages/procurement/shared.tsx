import type { ReactNode } from 'react';
import type { Point, Priority, Trend } from './aiApi';
import './procurement.css';

// Three kinds of numbers, always marked by shape and word as well as colour:
//   obs  = Observed   (recorded in the shop or the market: solid dot, solid line)
//   calc = Calculated (worked out from observed data by rules: diamond, tinted pill)
//   fc   = Forecast   (a model's estimate of the future: hollow dashed marker, dashed line, range band)
export type K = 'obs' | 'calc' | 'fc';
const KIND_NAME: Record<K, string> = { obs: 'Observed', calc: 'Calculated', fc: 'Forecast' };

export const TREND_TEXT: Record<Trend, string> = { RISING: '▲ Rising', FALLING: '▼ Falling', STABLE: '▬ Stable' };
export const PRIORITY_TEXT: Record<Priority, string> = { CRITICAL: 'Critical', HIGH: 'High', MEDIUM: 'Medium', LOW: 'Low' };

export const Kind = ({ k }: { k: K }) => <span className={`ai-kind kd-${k}`}>{KIND_NAME[k]}</span>;
export const V = ({ k, children }: { k: K; children: ReactNode }) => <span className={`ai-v v-${k}`}>{children}</span>;

export const KindLegend = () => (
  <p className="ai-legend" aria-label="Key">
    <Kind k="obs" /> recorded sales, stock and market prices
    <Kind k="calc" /> worked out from recorded data
    <Kind k="fc" /> simple trailing-sales estimate (not a machine-learning forecast)
  </p>
);

const numFmt = new Intl.NumberFormat('en-IN', { maximumFractionDigits: 2 });
export const n2 = (n: number | null) => (n === null ? '–' : numFmt.format(n));
export const money = (n: number | null, currency = 'INR') =>
  n === null ? '–' : new Intl.NumberFormat('en-IN', { style: 'currency', currency, maximumFractionDigits: 2 }).format(n);

const toTime = (d: string) => Date.parse(/^\d{4}-\d{2}-\d{2}$/.test(d) ? `${d}T00:00:00Z` : d);
export const fmtDate = (d: string | null) =>
  d === null || Number.isNaN(toTime(d))
    ? '–'
    : new Date(toTime(d)).toLocaleDateString('en-IN', { day: 'numeric', month: 'short', timeZone: 'UTC' });

export function buyLabel(d: string | null): string {
  if (!d) return '–';
  const today = new Date().toLocaleDateString('en-CA');
  return d < today ? `Overdue (${fmtDate(d)})` : d === today ? 'Today' : fmtDate(d);
}

export const Loading = () => (
  <div aria-busy="true" aria-live="polite">
    <p className="ai-sr">Loading</p>
    <div className="ai-skel" style={{ height: 90, marginBottom: 12 }} />
    <div className="ai-skel" style={{ height: 280 }} />
  </div>
);

export const ErrorBox = ({ message, onRetry }: { message: string; onRetry: () => void }) => (
  <div className="ai-error" role="alert">
    <p>{message}</p>
    <button type="button" onClick={onRetry}>Try again</button>
  </div>
);

interface ChartProps {
  label: string;
  observed: Point[];
  forecast: Point[];
  format: (n: number) => string;
  zero?: boolean;
  empty: string;
  observedName: string;
  forecastName: string;
}

export function SeriesChart({ label, observed, forecast, format, zero, empty, observedName, forecastName }: ChartProps) {
  const prep = <T extends Point>(a: T[]) =>
    a.map((p) => ({ ...p, t: toTime(p.date) })).filter((p) => !Number.isNaN(p.t)).sort((a1, b1) => a1.t - b1.t);
  const obs = prep(observed);
  const fc = prep(forecast);
  if (!obs.length && !fc.length) return <p className="ai-muted">{empty}</p>;

  const W = 720, H = 260, L = 60, R = 14, T = 12, B = 28;
  const times = [...obs, ...fc].map((p) => p.t);
  const x0 = Math.min(...times);
  const x1 = Math.max(...times) === x0 ? x0 + 86_400_000 : Math.max(...times);
  const vals = [...obs.map((p) => p.value), ...fc.flatMap((p) => [p.value, p.low ?? p.value, p.high ?? p.value])];
  let lo = Math.min(...vals), hi = Math.max(...vals);
  if (zero) lo = Math.min(0, lo);
  const pad = (hi - lo || 1) * 0.08;
  hi += pad;
  if (!zero) lo -= pad;

  const x = (t: number) => L + ((t - x0) / (x1 - x0)) * (W - L - R);
  const y = (v: number) => T + (1 - (v - lo) / (hi - lo)) * (H - T - B);
  const line = (pts: { t: number; value: number }[]) => pts.map((p, i) => `${i ? 'L' : 'M'}${x(p.t).toFixed(1)},${y(p.value).toFixed(1)}`).join(' ');

  const last = obs[obs.length - 1];
  const fcLine = last ? [last, ...fc] : fc;
  const band = fc.filter((p) => p.low !== null && p.high !== null);
  const bandPath = band.length > 1
    ? [...band.map((p) => `${x(p.t).toFixed(1)},${y(p.high as number).toFixed(1)}`),
       ...[...band].reverse().map((p) => `${x(p.t).toFixed(1)},${y(p.low as number).toFixed(1)}`)].join(' ')
    : '';
  const yTicks = [0, 1, 2, 3].map((i) => lo + ((hi - lo) * i) / 3);
  const xTicks = [0, 1, 2, 3, 4].map((i) => x0 + ((x1 - x0) * i) / 4);

  return (
    <div>
      <svg className="ai-chart" viewBox={`0 0 ${W} ${H}`} role="img" aria-label={`${label}. ${observedName}: ${obs.length} points. ${forecastName}: ${fc.length} points.`}>
        {yTicks.map((v) => (
          <g key={v}>
            <line className="ch-grid" x1={L} x2={W - R} y1={y(v)} y2={y(v)} />
            <text className="ch-tick" x={L - 6} y={y(v) + 4} textAnchor="end">{format(v)}</text>
          </g>
        ))}
        {xTicks.map((t) => (
          <text key={t} className="ch-tick" x={x(t)} y={H - 8} textAnchor="middle">{fmtDate(new Date(t).toISOString().slice(0, 10))}</text>
        ))}
        {bandPath && <polygon className="ch-band" points={bandPath} />}
        {last && fc.length > 0 && <line className="ch-split" x1={x(last.t)} x2={x(last.t)} y1={T} y2={H - B} />}
        {obs.length > 0 && <path className="ch-obs" d={line(obs)} fill="none" />}
        {fc.length > 0 && <path className="ch-fc" d={line(fcLine)} fill="none" />}
        {obs.length <= 40 && obs.map((p) => <circle key={p.date} className="ch-dot-obs" cx={x(p.t)} cy={y(p.value)} r="3" />)}
        {fc.length <= 40 && fc.map((p) => <circle key={p.date} className="ch-dot-fc" cx={x(p.t)} cy={y(p.value)} r="3" />)}
      </svg>
      <p className="ai-legend">
        <Kind k="obs" /> {observedName}
        {fc.length > 0 && (<><Kind k="fc" /> {forecastName}{band.length > 1 ? ' (shaded range)' : ''}</>)}
      </p>
      <details className="ai-data">
        <summary>View chart data as a table</summary>
        <div className="ai-scroll">
          <table className="ai-table">
            <thead><tr><th scope="col">Date</th><th scope="col">Type</th><th scope="col" className="ai-num">Value</th><th scope="col" className="ai-num">Range</th></tr></thead>
            <tbody>
              {obs.map((p) => <tr key={`o${p.date}`}><td>{fmtDate(p.date)}</td><td><Kind k="obs" /></td><td className="ai-num">{format(p.value)}</td><td className="ai-num">–</td></tr>)}
              {fc.map((p) => <tr key={`f${p.date}`}><td>{fmtDate(p.date)}</td><td><Kind k="fc" /></td><td className="ai-num">{format(p.value)}</td><td className="ai-num">{p.low !== null && p.high !== null ? `${format(p.low)} to ${format(p.high)}` : '–'}</td></tr>)}
            </tbody>
          </table>
        </div>
      </details>
    </div>
  );
}
