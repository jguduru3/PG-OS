import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { http, qs } from '@/core/api/http';
import type { Board, EmptyBed, Lang, RoomBoard } from '@/core/api/types';
import { inr, todayIST } from '@/core/format';
import { LANGS, useT } from '@/core/i18n';
import { AppHeader, Async, Button, Card, Chips, Empty, ErrorBox, Field, Icon, Input, ListRow, LeadIcon, Seg, Select, Sheet, Switch, initials, useToast } from '@/shared/ui/components';
import { useScope } from '@/features/common/api';
import { PropertyChip } from '@/layouts/StaffLayout';
import { tenantsApi, useTenantMutation } from '@/features/tenants/api';

interface BedRef { bedId: number; label: string; room: string; monthlyRent: number }

/** Beds by floor, rooms as cards, beds as initials (demo layout). Tap empty bed to fill it. */
export function BedsPage() {
  const t = useT();
  const nav = useNavigate();
  const [params, setParams] = useSearchParams();
  const { one, propertyId, properties } = useScope();
  const view = params.get('view') === 'empty' ? 'empty' : 'board';
  const [pid, setPid] = useState<number | null>(null);
  const boardPid = pid ?? propertyId ?? one;
  const [fill, setFill] = useState<BedRef>();
  const board = useQuery({ queryKey: ['board', boardPid], queryFn: () => http.get<Board>(`/api/properties/${boardPid}/beds`), enabled: view === 'board' && !!boardPid });
  const empty = useQuery({ queryKey: ['emptyBeds', propertyId], queryFn: () => http.get<EmptyBed[]>('/api/beds/empty' + qs({ propertyId })), enabled: view === 'empty' });

  if (!properties.length) return <><AppHeader title={t('navBeds')} /><div className="page"><Card><div className="col"><p>{t('noProperty')}</p><Button onClick={() => nav('/settings/properties')}>{t('addProperty')}</Button></div></Card></div></>;

  return (
    <>
      <AppHeader title={t('navBeds')} right={<PropertyChip />}>
        <Seg value={view} onChange={(v) => setParams(v === 'empty' ? { view: 'empty' } : {}, { replace: true })}
          options={[{ value: 'board', label: t('navBeds') }, { value: 'empty', label: t('emptyBeds') }]} />
      </AppHeader>
      <div className="page">
        {view === 'board' ? (
          <Async q={board} skeleton={360}>
            {(b) => {
              const floors = new Map<string, RoomBoard[]>();
              b.rooms.forEach((r) => { const k = r.floor ?? ''; floors.set(k, [...(floors.get(k) ?? []), r]); });
              return (
                <>
                  <div className="row between">
                    <span className="small muted b">{t('bedsFilled', { a: b.occupied + b.onNotice, b: b.total })}</span>
                    <Button variant="ghost" size="sm" icon={Icon.plus} onClick={() => setParams({ view: 'empty' })}>{t('addTenant')}</Button>
                  </div>
                  {propertyId === null && properties.length > 1 && (
                    <Chips value={String(boardPid)} onChange={(v) => setPid(Number(v))} options={properties.map((p) => ({ value: String(p.id), label: p.name }))} />
                  )}
                  <div className="legend">
                    <span><i style={{ background: 'color-mix(in oklab, var(--ink) 9%, transparent)' }} />{t('occupied')}</span>
                    <span><i style={{ background: 'var(--due-tint)' }} />{t('onNotice')}</span>
                    <span><i style={{ border: '1.5px dashed var(--faint)' }} />{t('empty')}</span>
                    <span><i style={{ background: 'var(--over)', borderRadius: '50%', width: 8, height: 8 }} />{t('rentUnpaid')}</span>
                  </div>
                  {b.rooms.length === 0 && <Card><Empty /></Card>}
                  {[...floors.entries()].map(([floor, rooms]) => {
                    const beds = rooms.flatMap((r) => r.beds);
                    const filled = beds.filter((x) => x.status !== 'EMPTY').length;
                    return (
                      <section key={floor} className="col" style={{ gap: 10 }}>
                        <div className="section-h"><h2>{floor ? t('floorN', { n: floor }) : t('noFloor')}</h2><span className="meta">{t('filledOf', { a: filled, b: beds.length })}</span></div>
                        <div className="rooms">
                          {rooms.map((r) => (
                            <div key={r.roomId} className="glass room">
                              <div className="room-h"><b>{r.room}</b><span className="muted">{t('sharing', { n: r.beds.length })}</span></div>
                              <div className="beds">
                                {r.beds.map((bed) => (
                                  <button key={bed.bedId} className={`bed ${bed.status}`} title={`${t('bed')} ${bed.label}${bed.tenantName ? ' · ' + bed.tenantName : ''}`}
                                    aria-label={`${t('bed')} ${bed.label} ${bed.tenantName ?? t('empty')}`}
                                    onClick={() => (bed.tenantId ? nav(`/tenants/${bed.tenantId}`) : setFill({ bedId: bed.bedId, label: bed.label, room: r.room, monthlyRent: bed.monthlyRent }))}>
                                    {bed.tenantName ? initials(bed.tenantName) : t('empty')}
                                    {bed.rentUnpaid && <span className="bdot" />}
                                  </button>
                                ))}
                              </div>
                            </div>
                          ))}
                        </div>
                      </section>
                    );
                  })}
                </>
              );
            }}
          </Async>
        ) : (
          <Async q={empty}>
            {(list) => (
              <Card flush>
                {list.length === 0 ? <Empty /> : (
                  <div className="list">
                    {list.map((e) => (
                      <ListRow key={e.bedId} lead={<LeadIcon icon={Icon.bed} />} title={`${t('room')} ${e.room} · ${t('bed')} ${e.label}`} sub={`${e.property} · ${inr(e.monthlyRent)}`}
                        onClick={() => setFill({ bedId: e.bedId, label: e.label, room: e.room, monthlyRent: e.monthlyRent })} />
                    ))}
                  </div>
                )}
              </Card>
            )}
          </Async>
        )}
      </div>
      {fill && <AddTenantSheet bed={fill} onClose={() => setFill(undefined)} />}
    </>
  );
}

/** Fill a bed in a minute: name and WhatsApp number are enough. */
function AddTenantSheet({ bed, onClose }: { bed: BedRef; onClose: () => void }) {
  const t = useT();
  const nav = useNavigate();
  const toast = useToast();
  const [f, setF] = useState({ name: '', phone: '', language: t.lang as Lang, moveInDate: todayIST(), monthlyRent: String(bed.monthlyRent), depositAmount: '', dateOfBirth: '', mealsEnabled: true });
  const m = useTenantMutation(() => tenantsApi.create({
    bedId: bed.bedId, name: f.name, phone: f.phone, language: f.language, moveInDate: f.moveInDate,
    monthlyRent: Number(f.monthlyRent), depositAmount: f.depositAmount ? Number(f.depositAmount) : undefined,
    dateOfBirth: f.dateOfBirth || undefined, mealsEnabled: f.mealsEnabled,
  }));
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value });
  return (
    <Sheet title={`${t('fillBed')} · ${bed.room} ${bed.label}`} onClose={onClose}>
      <Field label={t('name')}><Input value={f.name} onChange={set('name')} maxLength={120} autoFocus /></Field>
      <Field label={t('phone')}><Input inputMode="tel" value={f.phone} onChange={set('phone')} placeholder="98XXXXXXXX" /></Field>
      <div className="grid2">
        <Field label={t('monthlyRent')}><Input type="number" inputMode="decimal" value={f.monthlyRent} onChange={set('monthlyRent')} /></Field>
        <Field label={`${t('deposit')} (${t('optional')})`}><Input type="number" inputMode="decimal" value={f.depositAmount} onChange={set('depositAmount')} /></Field>
        <Field label={t('moveInDate')}><Input type="date" value={f.moveInDate} onChange={set('moveInDate')} /></Field>
        <Field label={`${t('dateOfBirth')} (${t('optional')})`}><Input type="date" value={f.dateOfBirth} onChange={set('dateOfBirth')} /></Field>
      </div>
      <Field label={t('language')}><Select value={f.language} onChange={set('language')}>{LANGS.map((l) => <option key={l.code} value={l.code}>{l.label}</option>)}</Select></Field>
      <div className="row between"><span>{t('meals')}</span><Switch label={t('meals')} checked={f.mealsEnabled} onChange={(v) => setF({ ...f, mealsEnabled: v })} /></div>
      <p className="tiny muted">{t('firstMonthNote')}</p>
      {m.error && <ErrorBox error={m.error} />}
      <Button block busy={m.isPending} disabled={!f.name || !f.phone} onClick={() => m.mutate(undefined, { onSuccess: (x) => { toast(t('saved')); onClose(); nav(`/tenants/${x.id}`); } })}>{t('fillBed')}</Button>
    </Sheet>
  );
}
