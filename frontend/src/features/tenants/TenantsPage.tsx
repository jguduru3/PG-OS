import { useEffect, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useNavigate, useSearchParams } from 'react-router-dom';
import type { Tenant } from '@/core/api/types';
import { downloadBlob, inr } from '@/core/format';
import { useT } from '@/core/i18n';
import { can, useSession } from '@/core/auth/session';
import { Async, Avatar, Badge, Button, Card, Chips, Empty, Icon, ListRow, PageHeader, Spinner } from '@/shared/ui/components';
import { useScope } from '@/features/common/api';
import { statusTone, useStatusLabel } from '@/features/rent/RentPage';
import { tenantsApi, type TenantFilter } from './api';

export function TenantRow({ t: x }: { t: Tenant }) {
  const t = useT();
  const nav = useNavigate();
  const label = useStatusLabel();
  return (
    <ListRow lead={<Avatar size="sm" name={x.name} />} title={<>{x.name} {x.status === 'NOTICE' && <Badge tone="warn">{t('onNotice')}</Badge>}</>}
      sub={`${x.room ?? '-'} ${x.bed ?? ''} · ${inr(x.monthlyRent)}${x.idVerified ? '' : ' · ID?'}`}
      right={x.status !== 'LEFT' && x.rentStatus !== 'NO_INVOICE' ? <Badge tone={statusTone[x.rentStatus]}>{label(x.rentStatus)}</Badge> : undefined}
      onClick={() => nav(`/tenants/${x.id}`)} />
  );
}

export function TenantsPage() {
  const t = useT();
  const s = useSession();
  const nav = useNavigate();
  const [params, setParams] = useSearchParams();
  const { propertyId } = useScope();
  const filter = (params.get('filter') as TenantFilter) || 'ALL';
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);
  const searchRef = useRef<HTMLInputElement>(null);
  useEffect(() => { if (params.get('focus') === 'search') searchRef.current?.focus(); }, [params]);

  const list = useQuery({ queryKey: ['tenants', propertyId, filter, page], queryFn: () => tenantsApi.list({ propertyId, filter, page }), enabled: q.trim().length < 2 });
  const search = useQuery({ queryKey: ['tenants', 'search', propertyId, q.trim()], queryFn: () => tenantsApi.search(q.trim(), propertyId), enabled: q.trim().length >= 2 });

  return (
    <div className="page">
      <PageHeader title={t('navTenants')} actions={can.manage(s?.role) && (
        <>
          <Button variant="ghost" size="sm" icon={Icon.upload} onClick={() => nav('/tenants/import')} aria-label={t('importExcel')} />
          <Button variant="ghost" size="sm" icon={Icon.download} aria-label={t('exportExcel')} onClick={async () => downloadBlob(await tenantsApi.exportSheet(propertyId), 'tenants.xlsx')} />
        </>
      )} />
      <label className="search">{Icon.search}<input ref={searchRef} type="search" placeholder={t('searchPh')} value={q} onChange={(e) => setQ(e.target.value)} /></label>
      {q.trim().length >= 2 ? (
        search.isLoading ? <Spinner /> : <Card flush>{search.data?.length ? <div className="list">{search.data.map((x) => <TenantRow key={x.id} t={x} />)}</div> : <Empty />}</Card>
      ) : (
        <>
          <Chips value={filter} onChange={(v) => { setPage(0); setParams({ filter: v }, { replace: true }); }} options={[
            { value: 'ALL', label: t('filterAll') }, { value: 'UNPAID', label: t('filterUnpaid') }, { value: 'ID_PENDING', label: t('filterIdPending') },
            { value: 'NOTICE', label: t('filterNotice') }, { value: 'LEFT', label: t('filterLeft') },
          ]} />
          <Async q={list}>
            {(d) => (
              <>
                <Card flush>{d.items.length ? <div className="list">{d.items.map((x) => <TenantRow key={x.id} t={x} />)}</div> : <Empty />}</Card>
                {d.total > d.size && (
                  <div className="row between">
                    <Button variant="secondary" disabled={page === 0} onClick={() => setPage(page - 1)}>{t('back')}</Button>
                    <span className="muted small">{page * d.size + 1}–{Math.min((page + 1) * d.size, d.total)} / {d.total}</span>
                    <Button variant="secondary" disabled={(page + 1) * d.size >= d.total} onClick={() => setPage(page + 1)}>{t('next')}</Button>
                  </div>
                )}
              </>
            )}
          </Async>
        </>
      )}
    </div>
  );
}
