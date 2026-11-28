import type { ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { http, qs } from '@/core/api/http';
import type { AuditEntry, Dashboard, Page, RentSummary, EmptyBed } from '@/core/api/types';
import { inr, month as fmtMonth, openWhatsApp, todayIST } from '@/core/format';
import { useT } from '@/core/i18n';
import { can, useSession } from '@/core/auth/session';
import { Avatar, Button, Card, Icon, ListRow, Section, Skeleton, type Tone } from '@/shared/ui/components';
import { useScope, useSettings } from '@/features/common/api';
import { PropertyChip } from '@/layouts/StaffLayout';
import { describe, when } from './activity';

function greeting(t: ReturnType<typeof useT>) {
  const h = Number(new Intl.DateTimeFormat('en-GB', { hour: 'numeric', timeZone: 'Asia/Kolkata' }).format(new Date()));
  return h < 12 ? t('greetMorning') : h < 17 ? t('greetAfternoon') : t('greetEvening');
}

/** Owner home, following the client demo: hero, WhatsApp summary, needs-you cards, services, activity. */
export function HomePage() {
  const t = useT();
  const nav = useNavigate();
  const s = useSession();
  const settings = useSettings();
  const { propertyId, properties, loading } = useScope();
  const ready = !loading && properties.length > 0;
  const dash = useQuery({ queryKey: ['dashboard', propertyId], queryFn: () => http.get<Dashboard>('/api/dashboard' + qs({ propertyId })), enabled: ready });
  const sum = useQuery({ queryKey: ['invoices', 'summary', propertyId], queryFn: () => http.get<RentSummary>('/api/invoices/summary' + qs({ propertyId })), enabled: ready });
  const empty = useQuery({ queryKey: ['emptyBeds', propertyId], queryFn: () => http.get<EmptyBed[]>('/api/beds/empty' + qs({ propertyId })), enabled: ready });
  const activity = useQuery({ queryKey: ['audit', 'home'], queryFn: () => http.get<Page<AuditEntry>>('/api/audit?size=4'), enabled: can.manage(s?.role) });
  const f = settings.data?.features;
  const firstName = (s?.name ?? '').split(' ')[0];

  const head = (
    <header className="apphead">
      <div className="row1">
        <Avatar name={settings.data?.brandName ?? s?.name} src={settings.data?.logoUrl} />
        <div className="grow">
          <div className="greet ellipsis">{greeting(t)}, {firstName}</div>
          <PropertyChip inline />
        </div>
        <button className="iconbtn" aria-label={t('recentActivity')} onClick={() => nav(can.manage(s?.role) ? '/activity' : '/requests')}>
          {Icon.bell}{(dash.data?.needsYou.paymentsToConfirm ?? 0) > 0 && <span className="ndot" />}
        </button>
      </div>
      <button className="search" onClick={() => nav('/tenants?focus=search')} style={{ textAlign: 'left' }}>{Icon.search}<span>{t('searchPh')}</span></button>
    </header>
  );

  if (!loading && properties.length === 0) {
    return <>{head}<div className="page"><Card><div className="col"><p>{t('noProperty')}</p><Button onClick={() => nav('/settings/properties')}>{t('addProperty')}</Button></div></Card></div></>;
  }

  const d = dash.data, r = sum.data;
  const pct = r && r.expected > 0 ? Math.round((r.collected / r.expected) * 100) : 0;
  const n = d?.needsYou;
  const oldest = n?.overdue.reduce((m, o) => Math.max(m, o.daysLate), 0) ?? 0;
  const emptyRent = (empty.data ?? []).reduce((a, b) => a + b.monthlyRent, 0);
  type NeedCard = { show: boolean; tone: Tone; icon: ReactNode; title: string; text: string; action: string; go: () => void };
  const allCards: NeedCard[] = n ? [
    { show: n.paymentsToConfirm > 0, tone: 'gold', icon: Icon.rupee, title: t(n.paymentsToConfirm === 1 ? 'needClaimT' : 'needClaimTs', { n: n.paymentsToConfirm }), text: t('needClaimS'), action: t('needClaimA'), go: () => nav('/rent?tab=confirm') },
    { show: (r?.overdueCount ?? 0) > 0, tone: 'bad', icon: Icon.alert, title: t('needOverT', { n: r?.overdueCount ?? 0 }), text: t('needOverS', { amt: inr(r?.overdueAmount), d: oldest }), action: t('needOverA'), go: () => nav('/rent?tab=remind') },
    { show: n.openRequests > 0, tone: 'info', icon: Icon.wrench, title: t('needReqT', { n: n.openRequests }), text: t('needReqS'), action: t('needReqA'), go: () => nav('/requests') },
    { show: !!f?.WISHES && n.birthdaysToday > 0, tone: 'ok', icon: Icon.gift, title: t('needBdayT', { n: n.birthdaysToday }), text: t('needBdayS', { pg: settings.data?.brandName ?? '' }), action: t('needBdayA'), go: () => nav('/wishes') },
    { show: n.emptyBeds > 0, tone: 'gray', icon: Icon.bed, title: t('needEmptyT', { n: n.emptyBeds }), text: t('needEmptyS', { amt: inr(emptyRent) }), action: t('needEmptyA'), go: () => nav('/beds?view=empty') },
    { show: n.movingOutThisWeek > 0, tone: 'warn', icon: Icon.door, title: t('needMoveT', { n: n.movingOutThisWeek }), text: t('needMoveS'), action: t('needMoveA'), go: () => nav('/tenants?filter=NOTICE') },
    { show: !!f?.ID_REGISTER && n.idsToVerify > 0, tone: 'gray', icon: Icon.idcard, title: t('needIdT', { n: n.idsToVerify }), text: t('needIdS'), action: t('needIdA'), go: () => nav('/tenants?filter=ID_PENDING') },
  ] : [];
  const cards = allCards.filter((c) => c.show);

  const services = [
    { label: t('navRent'), icon: Icon.rent, to: '/rent', show: true },
    { label: t('navBeds'), icon: Icon.bed, to: '/beds', show: true },
    { label: t('tenantsWord'), icon: Icon.users, to: '/tenants', show: true },
    { label: t('receipts'), icon: Icon.receipt, to: '/receipts', show: true },
    { label: t('navExpenses'), icon: Icon.wallet, to: '/expenses', show: true },
    { label: t('navFood'), icon: Icon.food, to: '/food', show: !!f?.FOOD },
    { label: t('navInsights'), icon: Icon.chart, to: '/insights', show: can.manage(s?.role) },
    { label: t('navRequests'), icon: Icon.alert, to: '/requests', show: true },
    { label: t('navWishes'), icon: Icon.gift, to: '/wishes', show: !!f?.WISHES },
    { label: t('navStaff'), icon: Icon.staff, to: '/staff', show: can.manage(s?.role) },
    { label: t('addons'), icon: Icon.addons, to: '/settings/addons', show: can.owner(s?.role) },
    { label: t('navRegister'), icon: Icon.shield, to: '/police-register', show: !!f?.ID_REGISTER },
    { label: t('navSettings'), icon: Icon.settings, to: '/profile', show: true },
  ].filter((x) => x.show);

  return (
    <>
      {head}
      <div className="page">
        {r ? (
          <div className="hero">
            <div className="row between"><span className="hero-l">{t('rentCollected', { month: fmtMonth(todayIST(), t.lang).split(' ')[0] })}</span><span className="glasspill">{pct}%</span></div>
            <div className="hero-v num">{inr(r.collected)}</div>
            <div className="hero-s">{t('ofExpected', { amt: inr(r.expected) })}</div>
            <div className="hero-bar"><i style={{ width: `${pct}%` }} /></div>
            <div className="row between">
              <div className="hero-s">
                {r.overdueCount > 0 && <div>{t('overdueSum', { n: r.overdueCount, amt: inr(r.overdueAmount) })}</div>}
                {r.dueCount > 0 && <div>{t('dueTodayN', { n: r.dueCount })}</div>}
              </div>
              {r.overdueCount + r.dueCount > 0 && <Button variant="onhero" size="sm" icon={Icon.whatsapp} onClick={() => nav('/rent?tab=remind')}>{t('notifyAll')}</Button>}
            </div>
          </div>
        ) : <Skeleton h={190} />}

        {d && (
          <button className="glass wa-row" onClick={() => openWhatsApp(d.dailySummary.link)}>
            <span className="wa-ic">{Icon.whatsapp}</span>
            <span className="grow"><span className="b" style={{ display: 'block' }}>{t('summaryT')}</span><span className="small muted">{t('summaryS')}</span></span>
            <span className="chev">{Icon.chev}</span>
          </button>
        )}

        {cards.length > 0 && (
          <Section title={t('needsYou')} meta={t('itemsN', { n: cards.length })}>
            <div className="carousel">
              {cards.map((c) => (
                <div key={c.title} className="glass ccard">
                  <span className={`c-ic tone-${c.tone}`}>{c.icon}</span>
                  <div className="c-t">{c.title}</div>
                  <div className="c-s">{c.text}</div>
                  <Button variant="soft" size="sm" onClick={c.go} style={{ alignSelf: 'flex-start' }}>{c.action}</Button>
                </div>
              ))}
            </div>
          </Section>
        )}

        <Card>
          <div className="col" style={{ gap: 14 }}>
            <h2>{t('services')}</h2>
            <div className="svc-grid">
              {services.map((x) => <button key={x.to + x.label} className="svc" onClick={() => nav(x.to)}><span className="svc-ic">{x.icon}</span>{x.label}</button>)}
            </div>
          </div>
        </Card>

        {f?.OFFERS && can.owner(s?.role) && (
          <button className="glass promo" onClick={() => nav('/offers')} style={{ border: 0, textAlign: 'left', width: '100%' }}>
            <span className="grow"><span className="tiny b" style={{ color: 'var(--gold)' }}>{t('partnerOffers')}</span><span className="small muted" style={{ display: 'block' }}>{t('partnerOffersS')}</span></span>
            <span className="c-ic tone-gold" style={{ width: 44, height: 44, borderRadius: 22, display: 'grid', placeItems: 'center' }}>{Icon.tag}</span>
          </button>
        )}

        {can.manage(s?.role) && activity.data && activity.data.items.length > 0 && (
          <Card flush>
            <div className="li" style={{ paddingBottom: 6 }}><h2 className="grow">{t('recentActivity')}</h2><Button variant="ghost" size="sm" onClick={() => nav('/activity')}>{t('seeAll')}</Button></div>
            <div className="list">
              {activity.data.items.map((e) => <ListRow key={e.id} lead={<Avatar size="sm" name={e.actorName} />} title={describe(e)} sub={when(e.at)} />)}
            </div>
          </Card>
        )}
      </div>
    </>
  );
}
