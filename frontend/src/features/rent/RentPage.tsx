import { useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { http, qs } from '@/core/api/http';
import type { InvoiceRow, Page, PendingClaim, RentSummary } from '@/core/api/types';
import { currentMonth, date, inr, month as fmtMonth, openWhatsApp } from '@/core/format';
import { useT } from '@/core/i18n';
import { AppHeader, Async, Avatar, Button, Card, Empty, Icon, ListRow, Seg, Sheet, Skeleton, errorMessage, useToast, type Tone } from '@/shared/ui/components';
import { useScope } from '@/features/common/api';
import { PropertyChip } from '@/layouts/StaffLayout';
import { rentApi, usePending, useRentMutation } from './api';
import { MarkPaidSheet } from './MarkPaidSheet';

export const statusTone: Record<string, Tone> = { PAID: 'ok', PARTIAL: 'warn', PENDING_CONFIRMATION: 'gold', UNPAID: 'bad', NO_INVOICE: 'gray' };
export function useStatusLabel() {
  const t = useT();
  return (s: string) => ({ PAID: t('paid'), PARTIAL: t('partial'), PENDING_CONFIRMATION: t('saysPaid'), UNPAID: t('unpaid') } as Record<string, string>)[s] ?? s;
}

/** All of this month's invoices in scope (up to 1,000), newest data first. */
async function allInvoices(propertyId: number | null, month: string): Promise<InvoiceRow[]> {
  const out: InvoiceRow[] = [];
  for (let page = 0; page < 5; page++) {
    const p = await http.get<Page<InvoiceRow>>('/api/invoices' + qs({ propertyId, month, page, size: 200 }));
    out.push(...p.items);
    if ((page + 1) * p.size >= p.total) break;
  }
  return out;
}

export function RentPage() {
  const t = useT();
  const nav = useNavigate();
  const toast = useToast();
  const [params, setParams] = useSearchParams();
  const { propertyId } = useScope();
  const [tab, setTab] = useState<'due' | 'paid'>('due');
  const [q, setQ] = useState('');
  const [pay, setPay] = useState<InvoiceRow>();
  const [remind, setRemind] = useState(params.get('tab') === 'remind');
  useEffect(() => { if (params.get('tab') === 'remind') setRemind(true); }, [params]);
  const month = currentMonth();
  const sum = useQuery({ queryKey: ['invoices', 'summary', propertyId], queryFn: () => http.get<RentSummary>('/api/invoices/summary' + qs({ propertyId })) });
  const list = useQuery({ queryKey: ['invoices', 'all', propertyId, month], queryFn: () => allInvoices(propertyId, month) });
  const pending = usePending(propertyId);
  const confirm = useRentMutation((id: number) => rentApi.confirm(id));
  const reject = useRentMutation((id: number) => rentApi.reject(id));

  const claims = useMemo(() => new Map((pending.data ?? []).map((c) => [c.invoiceId, c])), [pending.data]);
  const rows = useMemo(() => {
    const all = list.data ?? [];
    const term = q.trim().toLowerCase();
    const match = (i: InvoiceRow) => !term || i.tenantName.toLowerCase().includes(term) || (i.room ?? '').toLowerCase().includes(term) || i.phone.includes(term);
    const notPaid = all.filter((i) => i.status !== 'PAID').sort((a, b) => Number(claims.has(b.id)) - Number(claims.has(a.id)) || b.daysLate - a.daysLate);
    const paid = all.filter((i) => i.status === 'PAID');
    return { notPaid: notPaid.filter(match), paid: paid.filter(match), notPaidAll: notPaid };
  }, [list.data, claims, q]);
  const shown = tab === 'due' ? rows.notPaid : rows.paid;
  const outstanding = rows.notPaidAll.reduce((a, i) => a + i.amount - i.paidAmount, 0);

  const doConfirm = (c: PendingClaim) => confirm.mutate(c.paymentId, {
    onSuccess: (r) => { toast(`${t('receiptReady')} ${r.receipt.receiptNo}`); openWhatsApp(r.whatsapp.link); },
    onError: (e) => toast(errorMessage(e), true),
  });
  const notify = async (i: InvoiceRow) => { try { openWhatsApp((await rentApi.remind(i.id)).link); } catch (e) { toast(errorMessage(e), true); } };

  return (
    <>
      <AppHeader title={t('navRent')} right={<PropertyChip />} />
      <div className="page">
        <Async q={sum} skeleton={150}>
          {(s) => {
            const total = s.paidCount + s.dueCount + s.overdueCount || 1;
            return (
              <Card>
                <div className="col" style={{ gap: 10 }}>
                  <span className="small muted b">{t('rentCollected', { month: fmtMonth(s.month + '-01', t.lang).split(' ')[0] })}</span>
                  <div className="row between"><span className="num b" style={{ fontSize: 28 }}>{inr(s.collected)}</span><span className="muted small">{t('ofExpected', { amt: inr(s.expected) })}</span></div>
                  <div className="stack">
                    <i style={{ width: `${(s.paidCount / total) * 100}%`, background: 'var(--paid)' }} />
                    <i style={{ width: `${(s.dueCount / total) * 100}%`, background: '#e0a33b' }} />
                    <i style={{ width: `${(s.overdueCount / total) * 100}%`, background: 'var(--over)' }} />
                  </div>
                  <div className="grid3">
                    <Legend color="var(--paid)" label={t('paid')} n={t('tenantsN', { n: s.paidCount })} amt={inr(s.paidAmount)} />
                    <Legend color="#e0a33b" label={t('due')} n={t('tenantsN', { n: s.dueCount })} amt={inr(s.dueAmount)} />
                    <Legend color="var(--over)" label={t('overdue')} n={t('tenantsN', { n: s.overdueCount })} amt={inr(s.overdueAmount)} />
                  </div>
                </div>
              </Card>
            );
          }}
        </Async>

        <Seg value={tab} onChange={setTab} options={[{ value: 'due', label: `${t('notPaid')} ${rows.notPaidAll.length}` }, { value: 'paid', label: `${t('paid')} ${list.data ? list.data.length - rows.notPaidAll.length : ''}` }]} />
        <label className="search">{Icon.search}<input type="search" placeholder={t('searchPh')} value={q} onChange={(e) => setQ(e.target.value)} /></label>
        {tab === 'due' && rows.notPaidAll.length > 0 && (
          <div className="row between small"><span className="muted">{t('notPaidFirst', { amt: inr(outstanding) })}</span>
            <Button variant="ghost" size="sm" icon={Icon.whatsapp} onClick={() => setRemind(true)}>{t('notifyAll')}</Button></div>
        )}

        {list.isLoading ? <Skeleton h={300} /> : (
          <Card flush>
            {shown.length === 0 ? <Empty>{tab === 'due' ? t('allClear') : undefined}</Empty> : (
              <div className="list">
                {shown.map((i) => {
                  const claim = claims.get(i.id);
                  const due = i.amount - i.paidAmount;
                  const pill = claim ? { tone: 'gold' as Tone, text: t('saysPaid') }
                    : i.status === 'PAID' ? { tone: 'ok' as Tone, text: t('paid') }
                    : i.daysLate > 0 ? { tone: 'bad' as Tone, text: t('overdueD', { d: i.daysLate }) }
                    : { tone: 'warn' as Tone, text: t('dueOn', { date: date(i.dueDate, t.lang) }) };
                  return (
                    <div key={i.id} className="rr">
                      <Avatar size="sm" name={i.tenantName} />
                      <div className="grow">
                        <div className="row between"><button className="b" style={{ border: 0, background: 'none', padding: 0 }} onClick={() => nav(`/tenants/${i.tenantId}`)}>{i.tenantName}</button><span className="rr-amt num">{inr(i.status === 'PAID' ? i.amount : due)}</span></div>
                        <div className="row between small"><span className="muted">{t('room')} {i.room} · {t('bed')} {i.bed}</span><span className={`pill ${pill.tone}`}>{pill.text}</span></div>
                        {claim && <div className="tiny muted" style={{ marginTop: 6 }}>{t('claimNote', { ref: claim.reference ? ` (${claim.reference})` : '' })}</div>}
                        {i.status !== 'PAID' && (
                          <div className="rr-act">
                            {claim ? (
                              <>
                                <Button size="sm" icon={Icon.check} busy={confirm.isPending} onClick={() => doConfirm(claim)}>{t('confirmPaid')}</Button>
                                <Button size="sm" variant="ghost" busy={reject.isPending} onClick={() => reject.mutate(claim.paymentId, { onError: (e) => toast(errorMessage(e), true) })}>{t('notReceived')}</Button>
                              </>
                            ) : (
                              <>
                                <Button size="sm" onClick={() => setPay(i)}>{t('markPaid')}</Button>
                                <Button size="sm" variant="secondary" icon={Icon.whatsapp} onClick={() => notify(i)}>{t('notify')}</Button>
                              </>
                            )}
                          </div>
                        )}
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </Card>
        )}
      </div>
      {pay && <MarkPaidSheet invoiceId={pay.id} name={pay.tenantName} due={pay.amount - pay.paidAmount} onClose={() => setPay(undefined)} />}
      {remind && <RemindSheet propertyId={propertyId} onClose={() => { setRemind(false); setParams({}, { replace: true }); }} />}
    </>
  );
}

function Legend({ color, label, n, amt }: { color: string; label: string; n: string; amt: string }) {
  return (
    <div className="col" style={{ gap: 1 }}>
      <span className="tiny muted row" style={{ gap: 5 }}><i style={{ width: 8, height: 8, borderRadius: 2, background: color, display: 'inline-block' }} />{label}</span>
      <span className="b small">{n}</span><span className="tiny muted num">{amt}</span>
    </div>
  );
}

/** "Notify all": one ready WhatsApp reminder per overdue tenant, in their language. */
function RemindSheet({ propertyId, onClose }: { propertyId: number | null; onClose: () => void }) {
  const t = useT();
  const q = useQuery({ queryKey: ['reminders', propertyId], queryFn: () => rentApi.remindAll(propertyId) });
  const [sent, setSent] = useState<Set<string>>(new Set());
  return (
    <Sheet title={t('remindAll')} onClose={onClose}>
      <Async q={q}>
        {(list) => list.length === 0 ? <Empty>{t('allClear')}</Empty> : (
          <div className="list">
            {list.map((m) => (
              <ListRow key={m.link} title={m.text.split(',')[0]} sub={<span className="tiny">{m.text}</span>}
                right={<Button size="sm" variant={sent.has(m.link) ? 'secondary' : 'whatsapp'} onClick={() => { openWhatsApp(m.link); setSent(new Set(sent).add(m.link)); }}>{sent.has(m.link) ? '✓' : t('send')}</Button>} />
            ))}
          </div>
        )}
      </Async>
    </Sheet>
  );
}
