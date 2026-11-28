import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useParams } from 'react-router-dom';
import type { Tenant } from '@/core/api/types';
import { currentFy, date, inr, month, openWhatsApp, todayIST } from '@/core/format';
import { useT } from '@/core/i18n';
import { Async, Avatar, Badge, Button, Icon, Card, Check, DocViewer, Empty, ErrorBox, Field, Input, ListRow, PageHeader, Section, Select, Sheet, errorMessage, useToast } from '@/shared/ui/components';
import { useSettings } from '@/features/common/api';
import { MarkPaidSheet } from '@/features/rent/MarkPaidSheet';
import { rentApi } from '@/features/rent/api';
import { useStatusLabel } from '@/features/rent/RentPage';
import { tenantsApi, useTenant, useTenantMutation, type IdType } from './api';

type Panel = 'pay' | 'notice' | 'moveout' | 'id' | 'hra' | { receipt: number } | null;

export function TenantDetailPage() {
  const { id } = useParams();
  const q = useTenant(Number(id));
  return <div className="page"><Async q={q}>{(x) => <TenantDetail t={x} />}</Async></div>;
}

function TenantDetail({ t: x }: { t: Tenant }) {
  const t = useT();
  const toast = useToast();
  const label = useStatusLabel();
  const settings = useSettings();
  const [panel, setPanel] = useState<Panel>(null);
  const receipts = useQuery({ queryKey: ['tenant', x.id, 'receipts'], queryFn: () => tenantsApi.receipts(x.id) });
  const appLink = useTenantMutation(() => tenantsApi.appLink(x.id));
  const live = x.status !== 'LEFT';
  const due = x.currentDue ?? 0;

  const sendAppLink = () => appLink.mutate(undefined, { onSuccess: (r) => openWhatsApp(r.whatsapp.link), onError: (e) => toast(errorMessage(e), true) });
  const remind = async () => {
    try { openWhatsApp((await rentApi.remind(x.currentInvoiceId!)).link); } catch (e) { toast(errorMessage(e), true); }
  };

  return (
    <>
      <PageHeader back title={x.name} actions={<Badge tone={x.status === 'ACTIVE' ? 'ok' : x.status === 'NOTICE' ? 'warn' : 'gray'}>{x.status === 'ACTIVE' ? t('occupied') : x.status === 'NOTICE' ? t('onNotice') : t('filterLeft')}</Badge>} />

      <div className="hero">
        <div className="row" style={{ gap: 12 }}>
          <Avatar name={x.name} />
          <div className="grow"><div className="b">{x.name}</div><div className="hero-s">{t('room')} {x.room ?? '-'} · {t('bed')} {x.bed ?? '-'}</div></div>
          <span className="glasspill">{label(x.rentStatus)}</span>
        </div>
        <div className="hero-l" style={{ marginTop: 14 }}>{due > 0 ? t('due') : t('rentStatus')}</div>
        <div className="hero-v num">{due > 0 ? inr(due) : '✓ ' + label(x.rentStatus)}</div>
        <div className="hero-s">{t('monthlyRent')} {inr(x.monthlyRent)}</div>
        {live && x.currentInvoiceId && due > 0 && x.rentStatus !== 'PENDING_CONFIRMATION' && (
          <div className="grid2" style={{ marginTop: 14 }}>
            <Button variant="onhero" onClick={() => setPanel('pay')}>{t('markPaid')}</Button>
            <Button variant="onhero-ghost" icon={Icon.whatsapp} onClick={remind}>{t('remind')}</Button>
          </div>
        )}
      </div>

      <Card flush>
        <div className="list">
          <ListRow title={t('deposit')} right={<span className="num">{inr(x.depositAmount)}{x.depositRefunded ? ' ✓' : ''}</span>} />
          <ListRow title={t('phone')} sub={x.phone} right={<a className="btn ghost" href={`tel:${x.phone}`}>{t('call')}</a>} />
          <ListRow title={t('moveInDate')} right={date(x.moveInDate, t.lang)} />
          {x.moveOutDate && <ListRow title={t('moveOutDate')} right={date(x.moveOutDate, t.lang)} />}
          {x.dateOfBirth && <ListRow title={t('dateOfBirth')} right={date(x.dateOfBirth, t.lang)} />}
          <ListRow title={t('meals')} right={x.mealsEnabled ? t('yes') : t('no')} />
          {settings.data?.features.ID_REGISTER && (
            <ListRow title={t('idVerified')} right={x.idVerified ? <Badge tone="ok">✓</Badge> : live ? <Button variant="ghost" onClick={() => setPanel('id')}>{t('verifyId')}</Button> : '-'} />
          )}
        </div>
      </Card>

      {live && (
        <div className="grid2">
          <Button variant="whatsapp" icon={Icon.whatsapp} busy={appLink.isPending} onClick={sendAppLink}>{t('sendAppLink')}</Button>
          <Button variant="secondary" onClick={() => setPanel('hra')}>{t('hraReceipt')}</Button>
          {x.status === 'ACTIVE' && <Button variant="secondary" onClick={() => setPanel('notice')}>{t('giveNotice')}</Button>}
          <Button variant="danger" onClick={() => setPanel('moveout')}>{t('moveOut')}</Button>
        </div>
      )}

      <Section title={t('receipts')}>
        <Async q={receipts}>
          {(list) => (
            <Card flush>
              {list.length === 0 ? <Empty /> : (
                <div className="list">
                  {list.map((r) => <ListRow key={r.id} title={r.receiptNo} sub={month(r.period, t.lang)} right={<span className="num">{inr(r.amount)}</span>} onClick={() => setPanel({ receipt: r.id })} />)}
                </div>
              )}
            </Card>
          )}
        </Async>
      </Section>

      {panel === 'pay' && <MarkPaidSheet invoiceId={x.currentInvoiceId!} name={x.name} due={due} onClose={() => setPanel(null)} />}
      {panel === 'notice' && <NoticeSheet tenant={x} onClose={() => setPanel(null)} />}
      {panel === 'moveout' && <MoveOutSheet tenant={x} onClose={() => setPanel(null)} />}
      {panel === 'id' && <IdSheet tenant={x} onClose={() => setPanel(null)} />}
      {panel === 'hra' && <HraSheet tenant={x} onClose={() => setPanel(null)} />}
      {panel && typeof panel === 'object' && <Sheet title={t('receipts')} onClose={() => setPanel(null)}><DocViewer path={`/api/receipts/${panel.receipt}/html`} /></Sheet>}
    </>
  );
}

function NoticeSheet({ tenant, onClose }: { tenant: Tenant; onClose: () => void }) {
  const t = useT();
  const [d, setD] = useState(todayIST(30));
  const m = useTenantMutation(() => tenantsApi.notice(tenant.id, d));
  return (
    <Sheet title={t('giveNotice')} onClose={onClose}>
      <Field label={t('moveOutDate')}><Input type="date" min={todayIST()} value={d} onChange={(e) => setD(e.target.value)} /></Field>
      {m.error && <ErrorBox error={m.error} />}
      <Button block busy={m.isPending} onClick={() => m.mutate(undefined, { onSuccess: onClose })}>{t('save')}</Button>
    </Sheet>
  );
}

function MoveOutSheet({ tenant, onClose }: { tenant: Tenant; onClose: () => void }) {
  const t = useT();
  const [d, setD] = useState(todayIST());
  const [refunded, setRefunded] = useState(false);
  const m = useTenantMutation(() => tenantsApi.moveOut(tenant.id, { date: d, depositRefunded: refunded }));
  return (
    <Sheet title={`${t('moveOut')} · ${tenant.name}`} onClose={onClose}>
      <Field label={t('moveOutDate')}><Input type="date" value={d} onChange={(e) => setD(e.target.value)} /></Field>
      <Check label={`${t('depositRefunded')} (${inr(tenant.depositAmount)})`} checked={refunded} onChange={setRefunded} />
      {m.error && <ErrorBox error={m.error} />}
      <Button variant="danger" block busy={m.isPending} onClick={() => m.mutate(undefined, { onSuccess: onClose })}>{t('moveOut')}</Button>
    </Sheet>
  );
}

function IdSheet({ tenant, onClose }: { tenant: Tenant; onClose: () => void }) {
  const t = useT();
  const [f, setF] = useState({ idType: 'AADHAAR' as IdType, last4: '', address: '', consent: false });
  const m = useTenantMutation(() => tenantsApi.verifyId(tenant.id, f));
  return (
    <Sheet title={`${t('verifyId')} · ${tenant.name}`} onClose={onClose}>
      <p className="muted small" style={{ margin: 0 }}>{t('idNote')}</p>
      <Field label={t('idType')}>
        <Select value={f.idType} onChange={(e) => setF({ ...f, idType: e.target.value as IdType })}>
          {['AADHAAR', 'PASSPORT', 'DRIVING_LICENCE', 'VOTER_ID', 'PAN'].map((v) => <option key={v} value={v}>{v.replace('_', ' ')}</option>)}
        </Select>
      </Field>
      <Field label={t('last4')}><Input maxLength={4} inputMode={f.idType === 'AADHAAR' ? 'numeric' : 'text'} value={f.last4} onChange={(e) => setF({ ...f, last4: e.target.value.toUpperCase() })} /></Field>
      <Field label={t('address')}><Input value={f.address} maxLength={500} onChange={(e) => setF({ ...f, address: e.target.value })} /></Field>
      <Check label={t('consent')} checked={f.consent} onChange={(v) => setF({ ...f, consent: v })} />
      {m.error && <ErrorBox error={m.error} />}
      <Button block busy={m.isPending} disabled={!f.consent || f.last4.length !== 4 || !f.address} onClick={() => m.mutate(undefined, { onSuccess: onClose })}>{t('save')}</Button>
    </Sheet>
  );
}

function HraSheet({ tenant, onClose }: { tenant: Tenant; onClose: () => void }) {
  const t = useT();
  const [fy, setFy] = useState(currentFy());
  const start = Number(currentFy().slice(0, 4));
  const fys = [0, 1, 2].map((i) => `${start - i}-${String((start - i + 1) % 100).padStart(2, '0')}`);
  return (
    <Sheet title={`${t('hraReceipt')} · ${tenant.name}`} onClose={onClose}>
      <Field label={t('financialYear')}><Select value={fy} onChange={(e) => setFy(e.target.value)}>{fys.map((f) => <option key={f}>{f}</option>)}</Select></Field>
      <DocViewer key={fy} path={`/api/tenants/${tenant.id}/hra/html?fy=${fy}`} />
    </Sheet>
  );
}
