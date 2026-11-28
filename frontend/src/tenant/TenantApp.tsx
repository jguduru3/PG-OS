import { useEffect, useState, type ReactNode } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { NavLink, Outlet, useNavigate } from 'react-router-dom';
import type { Meal, MenuDay, MyInvoice, RequestCategory, TenantMe } from '@/core/api/types';
import { currentFy, date, inr, month, openWhatsApp, todayIST } from '@/core/format';
import { LANGS, i18n, useT } from '@/core/i18n';
import { session } from '@/core/auth/session';
import {
  AppHeader, Async, Avatar, Button, Card, Chips, DocViewer, Empty, ErrorBox, Field, Icon, Input, LeadIcon, ListRow,
  Section, Sheet, Skeleton, Switch, TextArea, useToast,
} from '@/shared/ui/components';
import { reqTone } from '@/features/requests/RequestsPage';
import { statusTone, useStatusLabel } from '@/features/rent/RentPage';
import { tenantApi, useMe } from './api';

const dow = (d: string) => ((new Date(d + 'T00:00:00').getDay() + 6) % 7) + 1;
const daysBetween = (a: string, b: string) => Math.round((new Date(b + 'T00:00:00').getTime() - new Date(a + 'T00:00:00').getTime()) / 86400000);
const pgWa = (m: TenantMe, text = '') => (m.pgPhone ? `https://wa.me/91${m.pgPhone}${text ? '?text=' + encodeURIComponent(text) : ''}` : '');

/** Tenant shell (demo layout): Home, Rent, Food, Help, Profile in a floating frosted bar. */
export function TenantLayout() {
  const t = useT();
  const me = useMe();
  const invoices = useQuery({ queryKey: ['my-invoices'], queryFn: tenantApi.invoices });
  useEffect(() => {
    if (!me.data) return;
    document.documentElement.style.setProperty('--brand', me.data.brandColor);
    i18n.setDefault(me.data.language);
  }, [me.data]);
  const unpaid = (invoices.data ?? []).filter((i) => i.status === 'UNPAID' || i.status === 'PARTIAL').length;
  const tabs: { to: string; label: string; icon: ReactNode; badge?: number }[] = [
    { to: '/me', label: t('navHome'), icon: Icon.home },
    { to: '/me/rent', label: t('navRent'), icon: Icon.rent, badge: unpaid },
    ...(me.data?.features.FOOD && me.data.mealsEnabled ? [{ to: '/me/food', label: t('navFood'), icon: Icon.food }] : []),
    { to: '/me/help', label: t('help'), icon: Icon.wrench },
    { to: '/me/profile', label: t('profile'), icon: Icon.user },
  ];
  return (
    <div className="shell">
      <Outlet />
      <nav className="tabbar" aria-label="Main">
        {tabs.map((x) => (
          <NavLink key={x.to} to={x.to} end className={({ isActive }) => (isActive ? 'active' : '')}>
            {x.icon}<span>{x.label}</span>{!!x.badge && <span className="tcount">{x.badge}</span>}
          </NavLink>
        ))}
      </nav>
    </div>
  );
}

/** Pay-rent hero shared by Home and Rent: amount, status, UPI and "I've paid". */
function RentHero({ me, invoices }: { me: TenantMe; invoices: MyInvoice[] }) {
  const t = useT();
  const toast = useToast();
  const qc = useQueryClient();
  const [claiming, setClaiming] = useState(false);
  const [ref, setRef] = useState('');
  const open = invoices.filter((i) => i.status === 'UNPAID' || i.status === 'PARTIAL').sort((a, b) => a.period.localeCompare(b.period));
  const pending = invoices.find((i) => i.status === 'PENDING_CONFIRMATION');
  const payable = open[0];
  const claim = useMutation({
    mutationFn: (id: number) => tenantApi.claim(id, ref || undefined),
    onSuccess: () => { toast(t('claimSent')); setClaiming(false); qc.invalidateQueries({ queryKey: ['me'] }); qc.invalidateQueries({ queryKey: ['my-invoices'] }); },
  });
  const show = payable ?? pending ?? invoices[0];
  if (!show) return null;
  const due = show.amount - show.paid;
  const late = payable ? daysBetween(payable.dueDate, todayIST()) : 0;
  const pill = payable ? (late > 0 ? t('overdueDays', { d: late }) : t('dueOn', { date: date(payable.dueDate, t.lang) }))
    : pending ? t('pendingConfirmation') : t('paid');
  return (
    <div className="hero">
      <div className="row between"><span className="hero-l">{t('rentFor', { month: month(show.period, t.lang) })}</span>
        <span className="glasspill" style={late > 0 ? { background: 'rgba(255,255,255,.95)', color: 'var(--over)' } : undefined}>{pill}</span></div>
      <div className="hero-v num">{inr(payable ? due : show.amount)}</div>
      {payable ? (
        <>
          {me.upiId && <div className="hero-s">{t('payUpiTo', { upi: me.upiId })}</div>}
          <div className="row between" style={{ marginTop: 14, gap: 10 }}>
            <span className="hero-s grow">{t('cashOk')}</span>
            {payable.upiLink && <a className="btn onhero sm" href={payable.upiLink}>{Icon.rupee}{t('payRent')}</a>}
          </div>
          <Button variant="onhero-ghost" size="sm" block style={{ marginTop: 10 }} onClick={() => setClaiming(true)}>{t('iHavePaid')}</Button>
        </>
      ) : <div className="hero-s" style={{ marginTop: 6 }}>{pending ? t('claimSent') : t('allPaid')}</div>}
      {claiming && payable && (
        <Sheet title={t('iHavePaid')} onClose={() => setClaiming(false)}>
          <p className="num"><b>{inr(due)}</b> · {month(payable.period, t.lang)}</p>
          <Field label={`${t('reference')} (${t('optional')})`}><Input value={ref} maxLength={60} onChange={(e) => setRef(e.target.value)} /></Field>
          {claim.error && <ErrorBox error={claim.error} />}
          <Button block busy={claim.isPending} onClick={() => claim.mutate(payable.id)}>{t('send')}</Button>
        </Sheet>
      )}
    </div>
  );
}

export function TenantHome() {
  const t = useT();
  const nav = useNavigate();
  const me = useMe();
  const invoices = useQuery({ queryKey: ['my-invoices'], queryFn: tenantApi.invoices });
  const requests = useQuery({ queryKey: ['my-requests'], queryFn: tenantApi.requests });
  const [hra, setHra] = useState(false);
  const m = me.data;
  const food = !!m?.features.FOOD && !!m?.mealsEnabled;
  return (
    <>
      <header className="apphead">
        <div className="row1">
          <Avatar name={m?.pgName} src={m?.logoUrl} />
          <div className="grow"><div className="greet ellipsis">{t('hello')}, {m?.name.split(' ')[0] ?? ''}</div>
            <div className="small muted ellipsis">{m ? `${m.pgName}, ${t('room').toLowerCase()} ${m.room ?? '-'}, ${t('bed').toLowerCase()} ${m.bed ?? '-'}` : ''}</div></div>
          {m?.pgPhone && <button className="iconbtn" aria-label={t('messagePg')} onClick={() => openWhatsApp(pgWa(m))}>{Icon.whatsapp}</button>}
        </div>
      </header>
      <div className="page">
        {m?.birthdayWish && <Card><p>🎂 {m.birthdayWish}</p></Card>}
        {m && invoices.data ? <RentHero me={m} invoices={invoices.data} /> : <Skeleton h={200} />}
        {m && (
          <Card>
            <div className="svc-grid">
              {[
                { label: t('payRent'), icon: Icon.rupee, go: () => nav('/me/rent') },
                { label: t('receipts'), icon: Icon.receipt, go: () => nav('/me/rent') },
                ...(food ? [{ label: t('navFood'), icon: Icon.food, go: () => nav('/me/food') }] : []),
                { label: t('navRequests'), icon: Icon.wrench, go: () => nav('/me/help') },
                { label: t('giveNotice'), icon: Icon.door, go: () => openWhatsApp(pgWa(m, t('noticeMsg', { name: m.name, room: m.room ?? '' }))) },
                { label: t('hraReceipt'), icon: Icon.doc, go: () => setHra(true) },
                ...(m.pgPhone ? [{ label: t('call'), icon: Icon.phone, go: () => { window.location.href = `tel:+91${m.pgPhone}`; } }] : []),
                { label: t('profile'), icon: Icon.settings, go: () => nav('/me/profile') },
              ].map((x) => <button key={x.label} className="svc" onClick={x.go}><span className="svc-ic">{x.icon}</span>{x.label}</button>)}
            </div>
          </Card>
        )}
        {food && <TodayMenu />}
        <Async q={requests} skeleton={80}>
          {(rs) => rs.length > 0 ? (
            <Card flush>
              <div className="li"><h2 className="grow">{t('myRequests')}</h2><Button variant="ghost" size="sm" onClick={() => nav('/me/help')}>{t('seeAll')}</Button></div>
              <div className="list">{rs.slice(0, 2).map((r) => (
                <ListRow key={r.id} lead={<LeadIcon icon={Icon.wrench} />} title={t(`req_${r.category}`)} sub={r.description} right={<span className={`pill ${reqTone[r.status]}`}>{t(`st_${r.status}`)}</span>} />
              ))}</div>
            </Card>
          ) : null}
        </Async>
        {m && m.depositHeld > 0 && (
          <Card>
            <div className="row"><div className="grow"><div className="tiny muted b">{t('deposit')}</div><div className="num b" style={{ fontSize: 22 }}>{inr(m.depositHeld)}</div><div className="tiny muted">{t('depositNote')}</div></div>
              <LeadIcon icon={Icon.shield} tone="ok" /></div>
          </Card>
        )}
      </div>
      {hra && <Sheet title={t('hraReceipt')} onClose={() => setHra(false)}><DocViewer path={tenantApi.hraPath(currentFy())} /></Sheet>}
    </>
  );
}

/** Today's menu with the "not eating dinner today" switch (demo layout). */
function TodayMenu() {
  const t = useT();
  const toast = useToast();
  const qc = useQueryClient();
  const menu = useQuery({ queryKey: ['my-menu'], queryFn: tenantApi.menu });
  const skips = useQuery({ queryKey: ['my-skips'], queryFn: tenantApi.skips });
  const today = todayIST();
  const set = useMutation({
    mutationFn: (skip: boolean) => tenantApi.setMeal(today, 'DINNER', skip),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['my-skips'] }),
    onError: (e: Error) => toast(e.message, true),
  });
  const md = menu.data?.find((x) => x.dayOfWeek === dow(today));
  const off = !!skips.data?.some((s) => s.date === today && s.meal === 'DINNER');
  return (
    <Card>
      <div className="col" style={{ gap: 10 }}>
        <div className="row between"><h2>{t('todaysMenu')}</h2><span className="small muted">{t.days[dow(today) - 1]}</span></div>
        {(['breakfast', 'lunch', 'dinner'] as const).map((k) => (
          <div key={k} className="row" style={{ gap: 12 }}><span className="small muted" style={{ width: 110 }}>{t(k)}</span><b className="small grow">{md?.[k] ?? '—'}</b></div>
        ))}
        <div className="row between" style={{ marginTop: 4 }}><b className="small">{t('notEatingDinner')}</b><Switch label={t('notEatingDinner')} checked={off} onChange={(v) => set.mutate(v)} /></div>
        <span className="tiny muted">{t('dinnerCutoff')}</span>
      </div>
    </Card>
  );
}

export function TenantRent() {
  const t = useT();
  const label = useStatusLabel();
  const me = useMe();
  const invoices = useQuery({ queryKey: ['my-invoices'], queryFn: tenantApi.invoices });
  const receipts = useQuery({ queryKey: ['my-receipts'], queryFn: tenantApi.receipts });
  const [doc, setDoc] = useState<string>();
  return (
    <>
      <AppHeader title={t('navRent')} right={<Button variant="soft" size="sm" icon={Icon.doc} onClick={() => setDoc(tenantApi.hraPath(currentFy()))}>{t('hraReceipt')}</Button>} />
      <div className="page">
        {me.data && invoices.data && <RentHero me={me.data} invoices={invoices.data} />}
        <Section title={t('myPayments')}>
          <Async q={invoices}>{(list) => (
            <Card flush>{list.length === 0 ? <Empty /> : <div className="list">{list.map((i) => (
              <ListRow key={i.id} lead={<LeadIcon icon={Icon.calendar} />} title={month(i.period, t.lang)} sub={`${inr(i.paid)} / ${inr(i.amount)}`} right={<span className={`pill ${statusTone[i.status]}`}>{label(i.status)}</span>} />
            ))}</div>}</Card>
          )}</Async>
        </Section>
        <Section title={t('receipts')}>
          <Async q={receipts}>{(list) => (
            <Card flush>{list.length === 0 ? <Empty /> : <div className="list">{list.map((r) => (
              <ListRow key={r.id} lead={<LeadIcon icon={Icon.receipt} tone="ok" />} title={r.receiptNo} sub={month(r.period, t.lang)} right={<b className="num">{inr(r.amount)}</b>} onClick={() => setDoc(`/api/tenant-app/receipts/${r.id}/html`)} />
            ))}</div>}</Card>
          )}</Async>
        </Section>
      </div>
      {doc && <Sheet title={t('receipts')} onClose={() => setDoc(undefined)}><DocViewer path={doc} /></Sheet>}
    </>
  );
}

const MEALS: Meal[] = ['BREAKFAST', 'LUNCH', 'DINNER'];

export function TenantFood() {
  const t = useT();
  const toast = useToast();
  const qc = useQueryClient();
  const menu = useQuery({ queryKey: ['my-menu'], queryFn: tenantApi.menu });
  const skips = useQuery({ queryKey: ['my-skips'], queryFn: tenantApi.skips });
  const [day, setDay] = useState<string>();
  const today = todayIST();
  const set = useMutation({
    mutationFn: (a: { d: string; meal: Meal; skip: boolean }) => tenantApi.setMeal(a.d, a.meal, a.skip),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['my-skips'] }),
    onError: (e: Error) => toast(e.message, true),
  });
  const skipped = (d: string, meal: Meal) => !!skips.data?.some((s) => s.date === d && s.meal === meal);
  const week = Array.from({ length: 7 }, (_, i) => todayIST(i));
  return (
    <>
      <AppHeader title={t('navFood')} />
      <div className="page">
        <Card>
          <div className="row between"><div className="grow"><b>{t('notEatingDinner')}</b><div className="tiny muted">{t('cookNote')}</div></div>
            <Switch label={t('notEatingDinner')} checked={skipped(today, 'DINNER')} onChange={(v) => set.mutate({ d: today, meal: 'DINNER', skip: v })} /></div>
        </Card>
        <Section title={t('thisWeekMenu')}>
          <Async q={menu}>{(mn) => (
            <Card flush><div className="list">
              {week.map((d) => {
                const md: MenuDay | undefined = mn.find((x) => x.dayOfWeek === dow(d));
                const offCount = MEALS.filter((m) => skipped(d, m)).length;
                return (
                  <ListRow key={d} title={<>{t.days[dow(d) - 1]} {d === today && <span className="pill ok nodot">{t('today')}</span>} {offCount > 0 && <span className="pill warn nodot">−{offCount}</span>}</>}
                    sub={[md?.breakfast, md?.lunch, md?.dinner].filter(Boolean).join(' · ') || '—'} onClick={() => setDay(d)} />
                );
              })}
            </div></Card>
          )}</Async>
        </Section>
        <p className="tiny muted">{t('mealsNote')}</p>
      </div>
      {day && (
        <Sheet title={`${t.days[dow(day) - 1]} · ${date(day, t.lang)}`} onClose={() => setDay(undefined)}>
          {MEALS.map((meal) => {
            const off = skipped(day, meal);
            return <div key={meal} className="row between"><span>{t(meal.toLowerCase())}</span>
              <Button size="sm" variant={off ? 'danger' : 'secondary'} onClick={() => set.mutate({ d: day, meal, skip: !off })}>{off ? t('notEating') : t('eating')}</Button></div>;
          })}
        </Sheet>
      )}
    </>
  );
}

const CATS: RequestCategory[] = ['WATER', 'ELECTRICITY', 'WIFI', 'CLEANING', 'FOOD', 'OTHER'];

export function TenantHelp() {
  const t = useT();
  const list = useQuery({ queryKey: ['my-requests'], queryFn: tenantApi.requests });
  const [raising, setRaising] = useState(false);
  const [open, setOpen] = useState<number>();
  const hist = useQuery({ queryKey: ['my-requests', open], queryFn: () => tenantApi.history(open!), enabled: !!open });
  return (
    <>
      <AppHeader title={t('navRequests')} right={<Button size="sm" icon={Icon.plus} onClick={() => setRaising(true)}>{t('newRequest')}</Button>} />
      <div className="page">
        <Async q={list}>{(rs) => (
          <Card flush>{rs.length === 0 ? <Empty /> : <div className="list">{rs.map((r) => (
            <ListRow key={r.id} lead={<LeadIcon icon={Icon.wrench} />} title={t(`req_${r.category}`)} sub={<>{r.description}<br /><span className="tiny">{date(r.createdAt, t.lang)}</span></>}
              right={<span className={`pill ${reqTone[r.status]}`}>{t(`st_${r.status}`)}</span>} onClick={() => setOpen(r.id)} />
          ))}</div>}</Card>
        )}</Async>
      </div>
      {raising && <RaiseSheet onClose={() => setRaising(false)} />}
      {open && (
        <Sheet title={t('history')} onClose={() => setOpen(undefined)}>
          <Async q={hist}>{(ev) => <div className="col" style={{ gap: 8 }}>{ev.map((e, i) => <div key={i} className="row between"><span className="small">{date(e.at, t.lang)}</span><span className={`pill ${reqTone[e.status]}`}>{t(`st_${e.status}`)}</span></div>)}</div>}</Async>
        </Sheet>
      )}
    </>
  );
}

function RaiseSheet({ onClose }: { onClose: () => void }) {
  const t = useT();
  const toast = useToast();
  const qc = useQueryClient();
  const [cat, setCat] = useState<RequestCategory>('WATER');
  const [desc, setDesc] = useState('');
  const [photo, setPhoto] = useState<File>();
  const raise = useMutation({
    mutationFn: () => tenantApi.raise(cat, desc, photo),
    onSuccess: () => { toast(t('saved')); qc.invalidateQueries({ queryKey: ['my-requests'] }); onClose(); },
  });
  return (
    <Sheet title={t('raiseRequest')} onClose={onClose}>
      <Chips value={cat} onChange={setCat} options={CATS.map((c) => ({ value: c, label: t(`req_${c}`) }))} />
      <Field label={t('describeProblem')}><TextArea value={desc} maxLength={1000} onChange={(e) => setDesc(e.target.value)} autoFocus /></Field>
      <Field label={`${t('addPhoto')} (${t('optional')})`}><Input type="file" accept="image/jpeg,image/png,image/webp" capture="environment" onChange={(e) => setPhoto(e.target.files?.[0])} /></Field>
      {raise.error && <ErrorBox error={raise.error} />}
      <Button block busy={raise.isPending} disabled={!desc.trim()} onClick={() => raise.mutate()}>{t('send')}</Button>
    </Sheet>
  );
}

export function TenantProfile() {
  const t = useT();
  const nav = useNavigate();
  const me = useMe();
  return (
    <>
      <AppHeader title={t('profile')} />
      <div className="page">
        <Async q={me}>{(m) => (
          <>
            <Card><div className="row" style={{ gap: 14 }}><Avatar size="lg" name={m.name} /><div><div className="b" style={{ fontSize: 17 }}>{m.name}</div><div className="small muted">+91 {m.phone}</div><div className="small muted">{m.pgName}</div></div></div></Card>
            <Card flush><div className="list">
              <ListRow title={t('room')} right={<b>{m.room ?? '-'}, {t('bed').toLowerCase()} {m.bed ?? '-'}</b>} />
              <ListRow title={t('joined')} right={<b>{date(m.moveInDate, t.lang)}</b>} />
              <ListRow title={t('monthlyRent')} right={<b className="num">{inr(m.monthlyRent)}</b>} />
              <ListRow title={t('deposit')} right={<b className="num">{inr(m.depositHeld)}</b>} />
              <ListRow title={t('meals')} right={<b>{m.mealsEnabled ? t('yes') : t('no')}</b>} />
            </div></Card>
            <Card>
              <div className="col" style={{ gap: 10 }}>
                <h3>{t('language')}</h3>
                <div className="langs3">{LANGS.map((l) => <button key={l.code} className={`chip ${t.lang === l.code ? 'on' : ''}`} onClick={() => i18n.set(l.code)}>{l.label}</button>)}</div>
                <span className="tiny muted">{t('langNote')}</span>
              </div>
            </Card>
            <Card flush><div className="list">
              {m.pgPhone && <ListRow lead={<LeadIcon icon={Icon.door} />} title={t('giveNotice')} sub={t('noticeSub')} onClick={() => openWhatsApp(pgWa(m, t('noticeMsg', { name: m.name, room: m.room ?? '' })))} />}
              {m.pgPhone && <ListRow lead={<LeadIcon icon={Icon.whatsapp} tone="ok" />} title={t('messagePg')} sub={`+91 ${m.pgPhone}`} onClick={() => openWhatsApp(pgWa(m))} />}
              <ListRow lead={<LeadIcon icon={Icon.logout} tone="bad" />} title={t('logout')} chevron={false} onClick={() => { session.set(null); nav('/login'); }} />
            </div></Card>
          </>
        )}</Async>
      </div>
    </>
  );
}
