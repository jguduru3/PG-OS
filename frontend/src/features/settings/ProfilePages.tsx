import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { http } from '@/core/api/http';
import type { AuditEntry, Feature, Offer, Page, Property, Settings } from '@/core/api/types';
import { LANGS, i18n, useT } from '@/core/i18n';
import { can, session, useSession } from '@/core/auth/session';
import { AppHeader, Async, Avatar, Button, Card, DocViewer, Empty, ErrorBox, Field, Icon, Input, LeadIcon, ListRow, Section, Select, Sheet, Switch, useToast } from '@/shared/ui/components';
import { keys, useInvalidate, useProperties, useScope, useSettings } from '@/features/common/api';
import { describe, when } from '@/features/home/activity';

const api = {
  save: (b: Partial<Settings>) => http.put<Settings>('/api/settings', b),
  feature: (f: Feature, enabled: boolean) => http.put<Record<Feature, boolean>>(`/api/settings/features/${f}?enabled=${enabled}`),
  addProperty: (b: { name: string; address?: string }) => http.post<Property>('/api/properties', b),
  addRoom: (pid: number, b: { name: string; floor?: string; beds: { label: string; monthlyRent: number }[] }) => http.post<unknown>(`/api/properties/${pid}/rooms`, b),
};

/** Profile hub (demo layout): business card, then settings rows. */
export function ProfilePage() {
  const t = useT();
  const nav = useNavigate();
  const s = useSession();
  const st = useSettings();
  const f = st.data?.features;
  const role = s?.role;
  const rows = [
    { show: can.owner(role), icon: Icon.palette, title: t('businessBranding'), sub: st.data ? `${st.data.brandName}${st.data.landlordPan ? ' · PAN ' + st.data.landlordPan : ''}` : '', to: '/settings/branding' },
    { show: can.owner(role), icon: Icon.rupee, title: t('paymentsWhatsapp'), sub: st.data?.upiId ?? '—', to: '/settings/payments' },
    { show: true, icon: Icon.globe, title: t('language'), sub: LANGS.find((l) => l.code === t.lang)?.label, to: '/settings/language' },
    { show: can.manage(role), icon: Icon.building, title: t('propertiesRooms'), sub: undefined, to: '/settings/properties' },
    { show: can.manage(role), icon: Icon.staff, title: t('navStaff'), sub: undefined, to: '/staff' },
    { show: can.owner(role), icon: Icon.addons, title: t('addons'), sub: f ? Object.entries(f).filter(([, v]) => v).map(([k]) => t(`f_${k}`)).join(', ') : '', to: '/settings/addons' },
    { show: can.rent(role) && !!f?.ID_REGISTER, icon: Icon.shield, title: t('navRegister'), sub: undefined, to: '/police-register' },
    { show: can.manage(role), icon: Icon.history, title: t('activityLog'), sub: undefined, to: '/activity' },
  ].filter((r) => r.show);
  return (
    <>
      <AppHeader title={t('profile')} />
      <div className="page">
        <Card>
          <div className="row" style={{ gap: 14 }}>
            <Avatar size="lg" name={st.data?.brandName ?? s?.name} src={st.data?.logoUrl} />
            <div className="grow"><div className="b" style={{ fontSize: 17 }}>{st.data?.brandName ?? '…'}</div>
              <div className="small muted">{s?.name}, {t(`role_${role}`).toLowerCase()}</div><div className="tiny muted">{t('planCloud')}</div></div>
          </div>
        </Card>
        <Card flush><div className="list">{rows.map((r) => <ListRow key={r.to} lead={<LeadIcon icon={r.icon} />} title={r.title} sub={r.sub} onClick={() => nav(r.to)} />)}</div></Card>
        <Card flush><ListRow lead={<LeadIcon icon={Icon.logout} tone="bad" />} title={t('logout')} onClick={() => { session.set(null); nav('/login'); }} chevron={false} /></Card>
      </div>
    </>
  );
}

function useSaveSettings() {
  const qc = useQueryClient();
  const toast = useToast();
  const t = useT();
  return useMutation({ mutationFn: api.save, onSuccess: (x) => { qc.setQueryData(keys.settings, x); toast(t('saved')); } });
}

const SWATCHES = ['#1f3a5f', '#0E7C66', '#6c3fc4', '#b4235a', '#c2410c', '#0f766e', '#334155', '#1d4ed8'];

export function BrandingPage() {
  const t = useT();
  const q = useSettings();
  return <><AppHeader back title={t('businessBranding')} /><div className="page"><Async q={q}>{(s) => <BrandingForm s={s} />}</Async></div></>;
}
function BrandingForm({ s }: { s: Settings }) {
  const t = useT();
  const m = useSaveSettings();
  const [f, setF] = useState({ brandName: s.brandName, brandColor: s.brandColor, logoUrl: s.logoUrl ?? '', landlordName: s.landlordName ?? '', landlordPan: s.landlordPan ?? '' });
  useEffect(() => { document.documentElement.style.setProperty('--brand', f.brandColor); }, [f.brandColor]);
  useEffect(() => () => { document.documentElement.style.setProperty('--brand', s.brandColor); }, [s.brandColor]);
  return (
    <>
      <div className="hero"><div className="row"><Avatar name={f.brandName} src={f.logoUrl || undefined} /><div><div className="b">{f.brandName || '—'}</div><div className="hero-s">{t('brand')}</div></div></div></div>
      <Card>
        <div className="col">
          <Field label={t('brandName')}><Input value={f.brandName} onChange={(e) => setF({ ...f, brandName: e.target.value })} /></Field>
          <Field label={t('brandColor')}>
            <div className="row wrap">
              {SWATCHES.map((c) => <button key={c} aria-label={c} onClick={() => setF({ ...f, brandColor: c })}
                style={{ width: 36, height: 36, borderRadius: 12, border: f.brandColor.toLowerCase() === c.toLowerCase() ? '3px solid var(--ink)' : '1px solid var(--glass-border)', background: c }} />)}
              <input type="color" aria-label={t('brandColor')} value={f.brandColor} onChange={(e) => setF({ ...f, brandColor: e.target.value })} style={{ width: 44, height: 36, border: 0, background: 'none' }} />
            </div>
          </Field>
          <Field label={t('logoUrl')}><Input value={f.logoUrl} placeholder="https://" onChange={(e) => setF({ ...f, logoUrl: e.target.value })} /></Field>
          <h3>{t('landlord')}</h3>
          <Field label={t('landlordName')}><Input value={f.landlordName} onChange={(e) => setF({ ...f, landlordName: e.target.value })} /></Field>
          <Field label={t('landlordPan')}><Input value={f.landlordPan} maxLength={10} onChange={(e) => setF({ ...f, landlordPan: e.target.value.toUpperCase() })} /></Field>
          {m.error && <ErrorBox error={m.error} />}
          <Button busy={m.isPending} onClick={() => m.mutate(Object.fromEntries(Object.entries(f).filter(([, v]) => v !== '')) as Partial<Settings>)}>{t('save')}</Button>
        </div>
      </Card>
    </>
  );
}

export function PaymentsPage() {
  const t = useT();
  const q = useSettings();
  const m = useSaveSettings();
  return (
    <><AppHeader back title={t('paymentsWhatsapp')} />
      <div className="page"><Async q={q}>{(s) => <PaymentsForm s={s} busy={m.isPending} error={m.error} onSave={(b) => m.mutate(b)} />}</Async></div></>
  );
}
function PaymentsForm({ s, busy, error, onSave }: { s: Settings; busy: boolean; error: unknown; onSave: (b: Partial<Settings>) => void }) {
  const t = useT();
  const [upi, setUpi] = useState(s.upiId ?? '');
  const [wa, setWa] = useState(s.whatsappNumber ?? '');
  return (
    <Card>
      <div className="col">
        <Field label={t('upiId')} hint={t('quickPayHint')}><Input value={upi} placeholder="name@okhdfcbank" onChange={(e) => setUpi(e.target.value)} /></Field>
        <Field label={t('whatsappNumber')}><Input inputMode="tel" value={wa} onChange={(e) => setWa(e.target.value)} /></Field>
        {!!error && <ErrorBox error={error} />}
        <Button busy={busy} onClick={() => onSave({ ...(upi ? { upiId: upi } : {}), ...(wa ? { whatsappNumber: wa } : {}) })}>{t('save')}</Button>
      </div>
    </Card>
  );
}

export function LanguagePage() {
  const t = useT();
  const s = useSession();
  const st = useSettings();
  const m = useSaveSettings();
  return (
    <><AppHeader back title={t('language')} />
      <div className="page">
        <Card flush><div className="list">
          {LANGS.map((l) => (
            <ListRow key={l.code} lead={<LeadIcon icon={Icon.globe} />} title={l.label} chevron={false}
              right={t.lang === l.code ? <span style={{ color: 'var(--brand)' }}>{Icon.check}</span> : undefined}
              onClick={() => { i18n.set(l.code); if (can.owner(s?.role) && st.data && st.data.language !== l.code) m.mutate({ language: l.code }); }} />
          ))}
        </div></Card>
        <p className="small muted">{t('langNote')}</p>
      </div></>
  );
}

export function AddonsPage() {
  const t = useT();
  const inv = useInvalidate();
  const st = useSettings();
  const m = useMutation({ mutationFn: (a: { f: Feature; v: boolean }) => api.feature(a.f, a.v), onSuccess: () => inv('settings') });
  const FEATURES: Feature[] = ['FOOD', 'WISHES', 'ID_REGISTER', 'MULTI_PROPERTY', 'GST_INVOICING', 'OFFERS'];
  return (
    <><AppHeader back title={t('addons')} />
      <div className="page"><Async q={st}>{(s) => (
        <Card flush><div className="list">
          {FEATURES.map((f) => <ListRow key={f} title={t(`f_${f}`)} right={<Switch label={t(`f_${f}`)} checked={s.features[f]} onChange={(v) => m.mutate({ f, v })} />} />)}
        </div></Card>
      )}</Async></div></>
  );
}

export function PropertiesPage() {
  const t = useT();
  const s = useSession();
  const props = useProperties();
  const [room, setRoom] = useState<Property>();
  const [adding, setAdding] = useState(false);
  return (
    <><AppHeader back title={t('propertiesRooms')} right={can.owner(s?.role) && <Button size="sm" icon={Icon.plus} onClick={() => setAdding(true)}>{t('addProperty')}</Button>} />
      <div className="page">
        <Async q={props}>{(list) => (
          <Card flush><div className="list">
            {list.length === 0 && <Empty>{t('noProperty')}</Empty>}
            {list.map((p) => <ListRow key={p.id} lead={<LeadIcon icon={Icon.building} />} title={p.name} sub={p.address} right={<span className="pill info nodot">+ {t('addRoom')}</span>} onClick={() => setRoom(p)} />)}
          </div></Card>
        )}</Async>
      </div>
      {adding && <AddPropertySheet onClose={() => setAdding(false)} />}
      {room && <AddRoomSheet p={room} onClose={() => setRoom(undefined)} />}
    </>
  );
}

function AddPropertySheet({ onClose }: { onClose: () => void }) {
  const t = useT();
  const inv = useInvalidate();
  const [name, setName] = useState('');
  const [address, setAddress] = useState('');
  const m = useMutation({ mutationFn: () => api.addProperty({ name, address: address || undefined }), onSuccess: () => { inv('properties', 'dashboard'); onClose(); } });
  return (
    <Sheet title={t('addProperty')} onClose={onClose}>
      <Field label={t('propertyName')}><Input value={name} onChange={(e) => setName(e.target.value)} autoFocus /></Field>
      <Field label={t('address')}><Input value={address} onChange={(e) => setAddress(e.target.value)} /></Field>
      {m.error && <ErrorBox error={m.error} />}
      <Button block busy={m.isPending} disabled={!name} onClick={() => m.mutate()}>{t('save')}</Button>
    </Sheet>
  );
}

function AddRoomSheet({ p, onClose }: { p: Property; onClose: () => void }) {
  const t = useT();
  const toast = useToast();
  const inv = useInvalidate();
  const [name, setName] = useState('');
  const [floor, setFloor] = useState('');
  const [beds, setBeds] = useState([{ label: 'A', rent: '' }, { label: 'B', rent: '' }]);
  const m = useMutation({
    mutationFn: () => api.addRoom(p.id, { name, floor: floor || undefined, beds: beds.map((b) => ({ label: b.label, monthlyRent: Number(b.rent) })) }),
    onSuccess: () => { inv('board', 'emptyBeds', 'dashboard'); toast(t('saved')); onClose(); },
  });
  const valid = name && beds.length && beds.every((b) => b.label && b.rent !== '' && Number(b.rent) >= 0);
  return (
    <Sheet title={`${t('addRoom')} · ${p.name}`} onClose={onClose}>
      <div className="grid2">
        <Field label={t('roomName')}><Input value={name} onChange={(e) => setName(e.target.value)} autoFocus /></Field>
        <Field label={t('floor')}><Input value={floor} onChange={(e) => setFloor(e.target.value)} /></Field>
      </div>
      <Field label={t('bedsInRoom')}>
        <div className="col" style={{ gap: 8 }}>
          {beds.map((b, i) => (
            <div key={i} className="row">
              <Input aria-label={t('bed')} value={b.label} style={{ width: 70 }} onChange={(e) => setBeds(beds.map((x, j) => (j === i ? { ...x, label: e.target.value } : x)))} />
              <Input aria-label={t('monthlyRent')} type="number" inputMode="decimal" placeholder={t('monthlyRent')} value={b.rent} onChange={(e) => setBeds(beds.map((x, j) => (j === i ? { ...x, rent: e.target.value } : x)))} />
              <button className="iconbtn" aria-label="remove" onClick={() => setBeds(beds.filter((_, j) => j !== i))}>{Icon.close}</button>
            </div>
          ))}
          <Button variant="soft" size="sm" icon={Icon.plus} onClick={() => setBeds([...beds, { label: String.fromCharCode(65 + beds.length), rent: beds[beds.length - 1]?.rent ?? '' }])}>{t('addBed')}</Button>
        </div>
      </Field>
      {m.error && <ErrorBox error={m.error} />}
      <Button block busy={m.isPending} disabled={!valid} onClick={() => m.mutate()}>{t('save')}</Button>
    </Sheet>
  );
}

export function ActivityPage() {
  const t = useT();
  const [page, setPage] = useState(0);
  const q = useQuery({ queryKey: ['audit', page], queryFn: () => http.get<Page<AuditEntry>>(`/api/audit?size=50&page=${page}`) });
  return (
    <><AppHeader back title={t('activityLog')} />
      <div className="page"><Async q={q}>{(d) => (
        <>
          <Card flush><div className="list">{d.items.length === 0 ? <Empty /> : d.items.map((e) => <ListRow key={e.id} lead={<Avatar size="sm" name={e.actorName} />} title={describe(e)} sub={when(e.at)} />)}</div></Card>
          {d.total > d.size && <div className="row between"><Button variant="secondary" size="sm" disabled={page === 0} onClick={() => setPage(page - 1)}>{t('back')}</Button><Button variant="secondary" size="sm" disabled={(page + 1) * d.size >= d.total} onClick={() => setPage(page + 1)}>{t('next')}</Button></div>}
        </>
      )}</Async></div></>
  );
}

export function RegisterPage() {
  const t = useT();
  const { one, properties } = useScope();
  const [pid, setPid] = useState<number | null>(null);
  const p = pid ?? one;
  return (
    <><AppHeader back title={t('navRegister')} />
      <div className="page">
        {properties.length > 1 && <Select value={p ?? ''} onChange={(e) => setPid(Number(e.target.value))}>{properties.map((x) => <option key={x.id} value={x.id}>{x.name}</option>)}</Select>}
        {p && <DocViewer key={p} path={`/api/properties/${p}/police-register/html`} />}
      </div></>
  );
}

export function OffersPage() {
  const t = useT();
  const inv = useInvalidate();
  const q = useQuery({ queryKey: ['offers'], queryFn: () => http.get<Offer[]>('/api/offers') });
  const m = useMutation({ mutationFn: (o: Offer) => (o.consented ? http.del(`/api/offers/${o.id}/consent`) : http.post(`/api/offers/${o.id}/consent`)), onSuccess: () => inv('offers') });
  return (
    <><AppHeader back title={t('partnerOffers')} />
      <div className="page">
        <p className="small muted">{t('partnerOffersS')}</p>
        <Async q={q}>{(list) => list.length === 0 ? <Card><Empty /></Card> : (
          <Section title={t('partnerOffers')}>
            {list.map((o) => (
              <Card key={o.id}><div className="col" style={{ gap: 8 }}>
                <span className="pill gold nodot">{o.category}</span><b>{o.title}</b>{o.details && <span className="small muted">{o.details}</span>}
                <Button size="sm" variant={o.consented ? 'secondary' : 'primary'} onClick={() => m.mutate(o)}>{o.consented ? '✓' : t('open')}</Button>
              </div></Card>
            ))}
          </Section>
        )}</Async>
      </div></>
  );
}
