import { useEffect, useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useSearchParams } from 'react-router-dom';
import { http, qs } from '@/core/api/http';
import type { FoodCost, MenuDay, Plates, Purchase } from '@/core/api/types';
import { currentMonth, date, inr, todayIST } from '@/core/format';
import { useT } from '@/core/i18n';
import { can, useSession } from '@/core/auth/session';
import { Async, Button, Card, Chips, Empty, ErrorBox, Field, Icon, Input, LeadIcon, ListRow, PageHeader, Section, Sheet, Stat, useToast } from '@/shared/ui/components';
import { useInvalidate, useScope } from '@/features/common/api';

const foodApi = {
  plates: (pid: number, d: string) => http.get<Plates>('/api/food/plates' + qs({ propertyId: pid, date: d })),
  menu: (pid: number) => http.get<MenuDay[]>('/api/food/menu' + qs({ propertyId: pid })),
  setMenu: (pid: number, d: MenuDay) => http.put<MenuDay[]>(`/api/food/menu/${pid}/${d.dayOfWeek}`, d),
  purchases: (pid: number, m: string) => http.get<Purchase[]>('/api/food/purchases' + qs({ propertyId: pid, month: m })),
  addPurchase: (b: { propertyId: number; item: string; amount: number }) => http.post<{ id: number }>('/api/food/purchases', b),
  cost: (pid: number) => http.get<FoodCost>('/api/food/cost-per-plate' + qs({ propertyId: pid })),
};

export function FoodPage() {
  const t = useT();
  const s = useSession();
  const inv = useInvalidate();
  const [params] = useSearchParams();
  const { one, propertyId, properties } = useScope();
  const [pid, setPid] = useState<number | null>(null);
  const p = pid ?? one;
  const [day, setDay] = useState(todayIST());
  const [editDay, setEditDay] = useState<MenuDay>();
  const [adding, setAdding] = useState(params.get('add') === '1');
  useEffect(() => { if (params.get('add') === '1') setAdding(true); }, [params]);

  const plates = useQuery({ queryKey: ['plates', p, day], queryFn: () => foodApi.plates(p!, day), enabled: !!p });
  const menu = useQuery({ queryKey: ['menu', p], queryFn: () => foodApi.menu(p!), enabled: !!p });
  const purchases = useQuery({ queryKey: ['purchases', p], queryFn: () => foodApi.purchases(p!, currentMonth()), enabled: !!p });
  const cost = useQuery({ queryKey: ['foodcost', p], queryFn: () => foodApi.cost(p!), enabled: !!p && can.manage(s?.role) });

  if (!p) return <div className="page"><Empty>{t('noProperty')}</Empty></div>;
  return (
    <div className="page">
      <PageHeader title={t('navFood')} />
      {propertyId === null && properties.length > 1 && (
        <Chips value={String(p)} onChange={(v) => setPid(Number(v))} options={properties.map((x) => ({ value: String(x.id), label: x.name }))} />
      )}
      <Section title={t('date')} action={<Input type="date" aria-label={t('date')} value={day} onChange={(e) => setDay(e.target.value)} style={{ width: 170 }} />}>
        <Async q={plates}>
          {(x) => (
            <div className="hero">
              <div className="row between"><span className="hero-l">{t('platesToCook')}</span><span className="glasspill">{x.eaters} {t('eaters')}</span></div>
              <div className="grid3" style={{ marginTop: 12 }}>
                {([['breakfast', x.breakfast], ['lunch', x.lunch], ['dinner', x.dinner]] as const).map(([k, v]) => (
                  <div key={k}><div className="hero-v num" style={{ fontSize: 30 }}>{v}</div><div className="hero-s">{t(k)}</div></div>
                ))}
              </div>
            </div>
          )}
        </Async>
      </Section>

      {cost.data && (
        <Card><div className="grid2"><Stat value={inr(cost.data.costPerPlate)} label={t('costPerPlate')} /><Stat value={cost.data.platesServed} label={t('platesServed')} /></div></Card>
      )}

      <Section title={t('weeklyMenu')}>
        <Async q={menu}>
          {(days) => (
            <Card flush>
              <div className="list">
                {days.map((d) => (
                  <ListRow key={d.dayOfWeek} title={t.days[d.dayOfWeek - 1]}
                    sub={[d.breakfast, d.lunch, d.dinner].filter(Boolean).join(' · ') || '—'}
                    onClick={can.rent(s?.role) || s?.role === 'COOK' ? () => setEditDay(d) : undefined} />
                ))}
              </div>
            </Card>
          )}
        </Async>
      </Section>

      <Section title={t('purchases')} action={<Button variant="ghost" onClick={() => setAdding(true)}>+ {t('add')}</Button>}>
        <Async q={purchases}>
          {(list) => (
            <Card flush>{list.length === 0 ? <Empty /> : <div className="list">{list.map((x) => <ListRow key={x.id} lead={<LeadIcon icon={Icon.food} />} title={x.item} sub={`${date(x.date, t.lang)} · ${x.recordedBy}`} right={<span className="num">{inr(x.amount)}</span>} />)}</div>}</Card>
          )}
        </Async>
      </Section>

      {editDay && <MenuSheet pid={p} day={editDay} onClose={() => setEditDay(undefined)} onSaved={() => inv('menu')} />}
      {adding && <PurchaseSheet pid={p} onClose={() => setAdding(false)} onSaved={() => inv('purchases', 'foodcost')} />}
    </div>
  );
}

function MenuSheet({ pid, day, onClose, onSaved }: { pid: number; day: MenuDay; onClose: () => void; onSaved: () => void }) {
  const t = useT();
  const [d, setD] = useState(day);
  const m = useMutation({ mutationFn: () => foodApi.setMenu(pid, d), onSuccess: () => { onSaved(); onClose(); } });
  return (
    <Sheet title={t.days[day.dayOfWeek - 1]} onClose={onClose}>
      {(['breakfast', 'lunch', 'dinner'] as const).map((k) => (
        <Field key={k} label={t(k)}><Input value={d[k] ?? ''} maxLength={300} onChange={(e) => setD({ ...d, [k]: e.target.value })} /></Field>
      ))}
      {m.error && <ErrorBox error={m.error} />}
      <Button block busy={m.isPending} onClick={() => m.mutate()}>{t('save')}</Button>
    </Sheet>
  );
}

function PurchaseSheet({ pid, onClose, onSaved }: { pid: number; onClose: () => void; onSaved: () => void }) {
  const t = useT();
  const toast = useToast();
  const [item, setItem] = useState('');
  const [amount, setAmount] = useState('');
  const m = useMutation({ mutationFn: () => foodApi.addPurchase({ propertyId: pid, item, amount: Number(amount) }), onSuccess: () => { onSaved(); toast(t('saved')); onClose(); } });
  return (
    <Sheet title={t('qaAddFood')} onClose={onClose}>
      <Field label={t('item')}><Input value={item} maxLength={200} onChange={(e) => setItem(e.target.value)} autoFocus /></Field>
      <Field label={t('amount')}><Input type="number" inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} /></Field>
      {m.error && <ErrorBox error={m.error} />}
      <Button block busy={m.isPending} disabled={!item || !(Number(amount) > 0)} onClick={() => m.mutate()}>{t('save')}</Button>
    </Sheet>
  );
}
