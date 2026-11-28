import { useEffect, useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useSearchParams } from 'react-router-dom';
import { http, qs } from '@/core/api/http';
import type { Expense, ExpenseCategory, Page } from '@/core/api/types';
import { currentMonth, date, inr, todayIST } from '@/core/format';
import { useT } from '@/core/i18n';
import { Async, Button, Card, Empty, ErrorBox, Field, Input, ListRow, PageHeader, Section, Select, Sheet, useToast } from '@/shared/ui/components';
import { useInvalidate, useScope } from '@/features/common/api';

const CATS: ExpenseCategory[] = ['LEASE', 'FOOD', 'SALARY', 'ELECTRICITY', 'WATER', 'INTERNET', 'MAINTENANCE', 'CLEANING', 'OTHER'];
const api = {
  list: (pid: number | null, m: string) => http.get<Page<Expense>>('/api/expenses' + qs({ propertyId: pid, month: m, size: 100 })),
  byCategory: (pid: number | null, m: string) => http.get<Record<string, number>>('/api/expenses/by-category' + qs({ propertyId: pid, month: m })),
  add: (b: { propertyId: number; category: ExpenseCategory; amount: number; details?: string; spentOn: string }) => http.post<{ id: number }>('/api/expenses', b),
};

export function ExpensesPage() {
  const t = useT();
  const [params] = useSearchParams();
  const { propertyId } = useScope();
  const [month, setMonth] = useState(currentMonth());
  const [adding, setAdding] = useState(params.get('add') === '1');
  useEffect(() => { if (params.get('add') === '1') setAdding(true); }, [params]);
  const list = useQuery({ queryKey: ['expenses', propertyId, month], queryFn: () => api.list(propertyId, month) });
  const cats = useQuery({ queryKey: ['expenses', 'cat', propertyId, month], queryFn: () => api.byCategory(propertyId, month) });
  const total = Object.values(cats.data ?? {}).reduce((a, b) => a + b, 0);
  return (
    <div className="page">
      <PageHeader title={t('navExpenses')} actions={<Button onClick={() => setAdding(true)}>+ {t('add')}</Button>} />
      <Input type="month" value={month} onChange={(e) => setMonth(e.target.value)} aria-label={t('month')} />
      <Section title={`${t('spendingByCategory')} · ${inr(total)}`}>
        <Async q={cats}>
          {(c) => (
            <Card>
              {Object.keys(c).length === 0 ? <Empty /> : (
                <div className="col" style={{ gap: 10 }}>
                  {Object.entries(c).map(([k, v]) => (
                    <div key={k} className="col" style={{ gap: 4 }}>
                      <div className="row between small"><span>{t(`cat_${k}`)}</span><span className="num">{inr(v)}</span></div>
                      <div className="bar"><i style={{ width: `${total ? (v / total) * 100 : 0}%` }} /></div>
                    </div>
                  ))}
                </div>
              )}
            </Card>
          )}
        </Async>
      </Section>
      <Async q={list}>
        {(d) => (
          <Card flush>
            {d.items.length === 0 ? <Empty /> : (
              <div className="list">
                {d.items.map((x) => <ListRow key={x.id} title={`${t(`cat_${x.category}`)}${x.details ? ' · ' + x.details : ''}`} sub={`${date(x.spentOn, t.lang)} · ${t('recordedBy')} ${x.recordedByName}`} right={<span className="num">{inr(x.amount)}</span>} />)}
              </div>
            )}
          </Card>
        )}
      </Async>
      {adding && <AddExpenseSheet onClose={() => setAdding(false)} />}
    </div>
  );
}

function AddExpenseSheet({ onClose }: { onClose: () => void }) {
  const t = useT();
  const toast = useToast();
  const inv = useInvalidate();
  const scope = useScope();
  const { one, properties } = scope;
  const [f, setF] = useState({ propertyId: one ?? 0, category: 'ELECTRICITY' as ExpenseCategory, amount: '', details: '', spentOn: todayIST() });
  // the PG list may arrive after the sheet opens (e.g. opened from a quick action)
  useEffect(() => { if (!f.propertyId && one) setF((x) => ({ ...x, propertyId: one })); }, [one, f.propertyId]);
  const m = useMutation({
    mutationFn: () => api.add({ ...f, amount: Number(f.amount), details: f.details || undefined }),
    onSuccess: () => { inv('expenses', 'dashboard'); toast(t('saved')); onClose(); },
  });
  return (
    <Sheet title={t('addExpense')} onClose={onClose}>
      {properties.length > 1 && (
        <Field label={t('properties')}><Select value={f.propertyId} onChange={(e) => setF({ ...f, propertyId: Number(e.target.value) })}>{properties.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}</Select></Field>
      )}
      <Field label={t('category')}><Select value={f.category} onChange={(e) => setF({ ...f, category: e.target.value as ExpenseCategory })}>{CATS.map((c) => <option key={c} value={c}>{t(`cat_${c}`)}</option>)}</Select></Field>
      <Field label={t('amount')}><Input type="number" inputMode="decimal" value={f.amount} onChange={(e) => setF({ ...f, amount: e.target.value })} autoFocus /></Field>
      <Field label={`${t('details')} (${t('optional')})`}><Input value={f.details} maxLength={300} onChange={(e) => setF({ ...f, details: e.target.value })} /></Field>
      <Field label={t('date')}><Input type="date" max={todayIST()} value={f.spentOn} onChange={(e) => setF({ ...f, spentOn: e.target.value })} /></Field>
      {m.error && <ErrorBox error={m.error} />}
      {/* never leave Save greyed out without saying why */}
      {scope.error ? <ErrorBox error={scope.error} onRetry={() => scope.refetch()} />
        : !scope.loading && properties.length === 0 ? <p className="small muted">{t('noProperty')}</p> : null}
      <Button block busy={m.isPending} disabled={!(Number(f.amount) > 0) || !f.propertyId} onClick={() => m.mutate()}>{t('save')}</Button>
    </Sheet>
  );
}
