// Tiny dependency-free SVG charts tuned for phone screens.
import { useId } from 'react';

export function Sparkline({ values, up = true }: { values: number[]; up?: boolean }) {
  if (values.length < 2) return null;
  const w = 64, h = 22, max = Math.max(...values), min = Math.min(...values), r = max - min || 1;
  const pts = values.map((v, i) => `${(i / (values.length - 1)) * w},${h - 2 - ((v - min) / r) * (h - 4)}`).join(' ');
  return <svg width={w} height={h} aria-hidden="true"><polyline points={pts} fill="none" stroke={up ? 'var(--paid)' : 'var(--over)'} strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" /></svg>;
}

/** Two series line chart: solid = actual, dashed = expected. */
export function LineChart({ labels, actual, expected, format }: { labels: string[]; actual: number[]; expected: number[]; format: (n: number) => string }) {
  const id = useId();
  const W = 320, H = 170, P = { l: 38, r: 12, t: 14, b: 22 };
  const all = [...actual, ...expected];
  const max = Math.max(1, ...all) * 1.08, min = Math.min(...all, max) * 0.85;
  const x = (i: number) => P.l + (i / Math.max(1, labels.length - 1)) * (W - P.l - P.r);
  const y = (v: number) => P.t + (1 - (v - min) / (max - min || 1)) * (H - P.t - P.b);
  const path = (vs: number[]) => vs.map((v, i) => `${i ? 'L' : 'M'}${x(i)},${y(v)}`).join(' ');
  const ticks = [0, 1, 2, 3].map((k) => min + ((max - min) * k) / 3);
  const last = actual.length - 1;
  return (
    <svg viewBox={`0 0 ${W} ${H}`} width="100%" role="img" aria-label="Collected vs expected">
      <defs><linearGradient id={id} x1="0" x2="0" y1="0" y2="1"><stop offset="0" stopColor="var(--brand)" stopOpacity=".28" /><stop offset="1" stopColor="var(--brand)" stopOpacity="0" /></linearGradient></defs>
      {ticks.map((v) => <g key={v}><line x1={P.l} x2={W - P.r} y1={y(v)} y2={y(v)} stroke="currentColor" opacity=".08" /><text x={P.l - 6} y={y(v) + 4} fontSize="10" textAnchor="end" fill="currentColor" opacity=".55">{format(v)}</text></g>)}
      <path d={`${path(actual)} L${x(last)},${H - P.b} L${x(0)},${H - P.b} Z`} fill={`url(#${id})`} />
      <path d={path(expected)} fill="none" stroke="currentColor" strokeOpacity=".45" strokeWidth="1.6" strokeDasharray="4 4" />
      <path d={path(actual)} fill="none" stroke="var(--brand)" strokeWidth="2.6" strokeLinejoin="round" />
      {actual.map((v, i) => <circle key={i} cx={x(i)} cy={y(v)} r={i === last ? 4.5 : 3} fill="var(--brand)" stroke="#fff" strokeWidth="1.5" />)}
      <text x={x(last)} y={y(actual[last]) - 10} fontSize="11" fontWeight="700" textAnchor="end" fill="currentColor">{format(actual[last])}</text>
      {labels.map((l, i) => <text key={l} x={x(i)} y={H - 6} fontSize="10" textAnchor="middle" fill="currentColor" opacity=".6">{l}</text>)}
    </svg>
  );
}

export const PALETTE = ['var(--brand)', '#7c6cf0', '#19b5a5', '#f0a43a', '#e5534b', '#4f8ef7', '#a0a8b5', '#c97bd8', '#5fbf6d', '#8a6411'];

export function Donut({ parts, center }: { parts: { label: string; value: number }[]; center: string }) {
  const total = parts.reduce((a, p) => a + p.value, 0) || 1;
  const R = 52, C = 2 * Math.PI * R;
  let off = 0;
  return (
    <svg viewBox="0 0 140 140" width="140" height="140" role="img" aria-label="Spending by category">
      <circle cx="70" cy="70" r={R} fill="none" stroke="currentColor" strokeOpacity=".08" strokeWidth="18" />
      {parts.map((p, i) => {
        const len = (p.value / total) * C;
        const el = <circle key={p.label} cx="70" cy="70" r={R} fill="none" stroke={PALETTE[i % PALETTE.length]} strokeWidth="18"
          strokeDasharray={`${Math.max(0, len - 2)} ${C}`} strokeDashoffset={-off} transform="rotate(-90 70 70)" strokeLinecap="butt" />;
        off += len;
        return el;
      })}
      <text x="70" y="74" textAnchor="middle" fontSize="15" fontWeight="800" fill="currentColor">{center}</text>
    </svg>
  );
}
