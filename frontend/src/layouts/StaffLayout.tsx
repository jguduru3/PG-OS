import { useEffect, useState, type ReactNode } from 'react';
import { NavLink, Outlet, useNavigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { http, qs } from '@/core/api/http';
import type { RentSummary } from '@/core/api/types';
import { Icon, Sheet } from '@/shared/ui/components';
import { i18n, useT } from '@/core/i18n';
import { can, useSession } from '@/core/auth/session';
import { propertyStore } from '@/core/property';
import { useScope, useSettings } from '@/features/common/api';

/** Owner/staff shell: floating frosted tab bar, + quick actions, brand colour. */
export function StaffLayout() {
  const t = useT();
  const s = useSession();
  const nav = useNavigate();
  const settings = useSettings();
  const { propertyId } = useScope();
  const [quick, setQuick] = useState(false);
  const role = s?.role;
  const rent = can.rent(role);
  const summary = useQuery({
    queryKey: ['invoices', 'summary', propertyId],
    queryFn: () => http.get<RentSummary>('/api/invoices/summary' + qs({ propertyId })),
    enabled: rent, staleTime: 30_000,
  });

  useEffect(() => {
    if (!settings.data) return;
    document.documentElement.style.setProperty('--brand', settings.data.brandColor);
    document.querySelector('meta[name=theme-color]')?.setAttribute('content', settings.data.brandColor);
    i18n.setDefault(settings.data.language);
  }, [settings.data]);

  const badge = (summary.data?.overdueCount ?? 0) + (summary.data?.claimCount ?? 0);
  const tabs: { to: string; label: string; icon: ReactNode; badge?: number }[] = role === 'COOK'
    ? [{ to: '/food', label: t('navFood'), icon: Icon.food }, { to: '/profile', label: t('profile'), icon: Icon.user }]
    : [
        { to: '/', label: t('navHome'), icon: Icon.home },
        { to: '/rent', label: t('navRent'), icon: Icon.rent, badge },
        { to: '/beds', label: t('navBeds'), icon: Icon.bed },
        can.manage(role) ? { to: '/insights', label: t('navInsights'), icon: Icon.chart } : { to: '/tenants', label: t('navTenants'), icon: Icon.users },
        { to: '/profile', label: t('profile'), icon: Icon.user },
      ];
  const f = settings.data?.features;
  const go = (to: string) => { setQuick(false); nav(to); };
  const actions = [
    { show: rent, label: t('qaAddTenant'), icon: Icon.users, to: '/beds?view=empty' },
    { show: rent, label: t('qaAddExpense'), icon: Icon.receipt, to: '/expenses?add=1' },
    { show: !!f?.FOOD, label: t('qaAddFood'), icon: Icon.food, to: '/food?add=1' },
    { show: rent, label: t('qaRemindAll'), icon: Icon.whatsapp, to: '/rent?tab=remind' },
    { show: rent && !!f?.WISHES, label: t('qaWishes'), icon: Icon.gift, to: '/wishes' },
    { show: rent, label: t('qaEmptyBed'), icon: Icon.bed, to: '/beds?view=empty' },
  ].filter((a) => a.show);

  return (
    <div className="shell">
      <Outlet />
      {actions.length > 0 && <button className="fab" aria-label={t('quickActions')} onClick={() => setQuick(true)}>{Icon.plus}</button>}
      <nav className="tabbar" aria-label="Main">
        {tabs.map((x) => (
          <NavLink key={x.to} to={x.to} end={x.to === '/'} className={({ isActive }) => (isActive ? 'active' : '')}>
            {x.icon}<span>{x.label}</span>
            {!!x.badge && <span className="tcount">{x.badge}</span>}
          </NavLink>
        ))}
      </nav>
      {quick && (
        <Sheet title={t('quickActions')} onClose={() => setQuick(false)}>
          <div className="qa-grid">
            {actions.map((a) => (
              <button key={a.label} className="svc" onClick={() => go(a.to)}><span className="svc-ic">{a.icon}</span>{a.label}</button>
            ))}
          </div>
        </Sheet>
      )}
    </div>
  );
}

/** Property switcher chip used in page headers ("All properties ⌄"). */
export function PropertyChip({ inline }: { inline?: boolean }) {
  const t = useT();
  const { propertyId, properties } = useScope();
  if (properties.length < 2) return inline ? <span className="propchip">{Icon.building}{properties[0]?.name ?? ''}</span> : null;
  const sel = (
    <select aria-label={t('properties')} value={propertyId ?? ''} onChange={(e) => propertyStore.set(e.target.value ? Number(e.target.value) : null)}>
      <option value="">{t('allProperties')}</option>
      {properties.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
    </select>
  );
  return inline ? <span className="propchip">{Icon.building}{sel} ⌄</span> : <span className="chip-prop">{sel}</span>;
}
