import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { http, qs } from '@/core/api/http';
import type { Insights, MonthPoint } from '@/core/api/types';
import { inr } from '@/core/format';
import { useT } from '@/core/i18n';
import { AppHeader, Async, Card, Empty, Seg, Section } from '@/shared/ui/components';
import { Donut, LineChart, PALETTE, Sparkline } from '@/shared/ui/charts';
import { useScope } from '@/features/common/api';
import { PropertyChip } from '@/layouts/StaffLayout';

const lakh = (n: number) => (Math.abs(n) >= 100000 ? `${(n / 100000).toFixed(1)}L` : Math.abs(n) >= 1000 ? `${Math.round(n / 1000)}k` : `${Math.round(n)}`);

export function InsightsPage() {
  const t = useT();
  const { propertyId } = useScope();
  const [months, setMonths] = useState<'3' | '6'>('6');
  const q = useQuery({ queryKey: ['insights', propertyId], queryFn: () => http.get<Insights>('/api/insights' + qs({ propertyId })) });
  const series = useQuery({ queryKey: ['insights', 'series', propertyId, months], queryFn: () => http.get<MonthPoint[]>('/api/insights/series' + qs({ propertyId, months })) });
  const fmt = (k: string, v: number) => (k === 'profit' ? '₹' + lakh(v) : k.endsWith('Pct') ? `${Math.round(v)}%` : `${v}`);
  const good = (k: string, c: number) => (k === 'avgDaysToCollect' ? c <= 0 : c >= 0);
  const spark = (k: string) => {
    const s = series.data ?? [];
    if (k === 'collectionRatePct') return s.map((p) => (p.expected ? p.collected / p.expected : 0));
    if (k === 'profit') return s.map((p) => p.collected - p.expenses);
    return s.map((p) => p.collected);
  };
  return (
    <>
      <AppHeader title={t('navInsights')} right={<PropertyChip />}>
        <Seg value={months} onChange={setMonths} options={[{ value: '3', label: t('months3') }, { value: '6', label: t('months6') }]} />
      </AppHeader>
      <div className="page">
        <Async q={q} skeleton={260}>
          {(d) => {
            const spend = Object.entries(d.spendingByCategory).map(([label, value]) => ({ label, value }));
            const spendTotal = spend.reduce((a, b) => a + b.value, 0);
            const ageTotal = Object.values(d.unpaidByAge).reduce((a, b) => a + b, 0);
            return (
              <>
                <div className="grid2">
                  {d.keyNumbers.map((k) => (
                    <div key={k.key} className="glass kpi">
                      <div className="row between"><span className="k">{t(k.key)}</span><Sparkline values={spark(k.key)} up={good(k.key, k.change)} /></div>
                      <span className="v num">{fmt(k.key, k.value)}</span>
                      <span className={`delta ${good(k.key, k.change) ? 'up' : 'down'}`}>{k.change >= 0 ? '▲' : '▼'} {k.change >= 0 ? '+' : '−'}{fmt(k.key, Math.abs(k.change))}</span>
                    </div>
                  ))}
                </div>
                <p className="tiny muted">{t('insightsNote')}</p>

                <Card>
                  <div className="col" style={{ gap: 10 }}>
                    <h2>{t('collectedVsExpected')}</h2>
                    <div className="legend"><span><i style={{ background: 'var(--brand)', height: 3 }} />{t('collected')}</span><span><i style={{ borderTop: '2px dashed var(--muted)', height: 0 }} />{t('expected')}</span></div>
                    <Async q={series} skeleton={170}>
                      {(s) => <LineChart labels={s.map((p) => new Date(p.month + '-01T00:00:00').toLocaleDateString('en-IN', { month: 'short' }))}
                        actual={s.map((p) => p.collected)} expected={s.map((p) => p.expected)} format={(n) => lakh(n)} />}
                    </Async>
                  </div>
                </Card>

                <Section title={t('findings')}>
                  <Card><ul className="col" style={{ margin: 0, paddingLeft: 18, gap: 8 }}>{d.findings.map((f) => <li key={f}>{f}</li>)}</ul></Card>
                </Section>

                <Section title={t('whereMoneyGoes')}>
                  <Card>
                    {spend.length === 0 ? <Empty /> : (
                      <div className="row" style={{ gap: 18, alignItems: 'center' }}>
                        <Donut parts={spend} center={'₹' + lakh(spendTotal)} />
                        <div className="dleg grow">
                          {spend.map((p, i) => <span key={p.label}><i style={{ background: PALETTE[i % PALETTE.length] }} /><span className="grow">{t(`cat_${p.label}`)}</span><b className="num">{inr(p.value)}</b></span>)}
                        </div>
                      </div>
                    )}
                  </Card>
                </Section>

                <Section title={t('unpaidByAge')}>
                  <Card>
                    <div className="col" style={{ gap: 12 }}>
                      {Object.entries(d.unpaidByAge).map(([k, v]) => (
                        <div key={k} className="col" style={{ gap: 5 }}>
                          <div className="row between small"><span>{k} {t('daysLate')}</span><b className="num">{inr(v)}</b></div>
                          <div className="bar"><i style={{ width: `${ageTotal ? (v / ageTotal) * 100 : 0}%`, background: 'linear-gradient(90deg, #f0a43a, var(--over))' }} /></div>
                        </div>
                      ))}
                    </div>
                  </Card>
                </Section>

                {d.properties.length > 1 && (
                  <Section title={t('compareProperties')}>
                    <Card flush>
                      <div className="list">
                        {d.properties.map((p) => (
                          <div key={p.propertyId} className="li" style={{ flexDirection: 'column', alignItems: 'stretch', gap: 8 }}>
                            <div className="row between"><b>{p.name}</b><span className="small muted">{Math.round(p.occupancyPct)}% · {p.occupied}/{p.beds}</span></div>
                            <div className="bar"><i style={{ width: `${p.invoiced ? (p.collected / p.invoiced) * 100 : 0}%` }} /></div>
                            <div className="row between tiny muted"><span>{t('collected')} {inr(p.collected)} / {inr(p.invoiced)}</span><span>{t('navExpenses')} {inr(p.expenses)}</span></div>
                          </div>
                        ))}
                      </div>
                    </Card>
                  </Section>
                )}
              </>
            );
          }}
        </Async>
      </div>
    </>
  );
}
