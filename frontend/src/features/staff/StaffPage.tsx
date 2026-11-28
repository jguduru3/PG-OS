import { useEffect, useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { http } from '@/core/api/http';
import type { InviteResult, StaffMember } from '@/core/api/types';
import type { Role } from '@/core/auth/session';
import { openWhatsApp } from '@/core/format';
import { useT } from '@/core/i18n';
import { can, useSession } from '@/core/auth/session';
import { Async, Badge, Button, Card, Check, ErrorBox, Field, Input, ListRow, PageHeader, Select, Sheet, Empty } from '@/shared/ui/components';
import { useInvalidate, useScope } from '@/features/common/api';

const api = {
  list: () => http.get<StaffMember[]>('/api/staff'),
  invite: (b: { name: string; mobile: string; role: Role; propertyIds: number[] }) => http.post<InviteResult>('/api/staff', b),
  update: (id: number, b: { role?: Role; propertyIds?: number[]; active?: boolean }) => http.patch<StaffMember>(`/api/staff/${id}`, b),
  resetPin: (id: number) => http.post<InviteResult>(`/api/staff/${id}/reset-pin`),
  reinvite: (id: number) => http.post<InviteResult>(`/api/staff/${id}/reinvite`),
};

export function StaffPage() {
  const t = useT();
  const s = useSession();
  const q = useQuery({ queryKey: ['staff'], queryFn: api.list });
  const [inviting, setInviting] = useState(false);
  const [open, setOpen] = useState<StaffMember>();
  return (
    <div className="page">
      <PageHeader title={t('navStaff')} actions={<Button onClick={() => setInviting(true)}>+ {t('inviteStaff')}</Button>} />
      <Async q={q}>
        {(list) => (
          <Card flush>
            {list.length === 0 ? <Empty /> : <div className="list">{list.map((m) => (
              <ListRow key={m.id} title={<>{m.name} {!m.active && <Badge tone="gray">✕</Badge>}</>} sub={`${t(`role_${m.role}`)} · ${m.mobile}`}
                right={!m.pinSet ? <Badge tone="info">{t('pinPending')}</Badge> : undefined}
                onClick={m.id !== s?.userId && m.role !== 'OWNER' ? () => setOpen(m) : undefined} />
            ))}</div>}
          </Card>
        )}
      </Async>
      {inviting && <InviteSheet onClose={() => setInviting(false)} />}
      {open && <MemberSheet m={open} onClose={() => setOpen(undefined)} />}
    </div>
  );
}

function SentLink({ r, onClose }: { r: InviteResult; onClose: () => void }) {
  const t = useT();
  return (
    <Sheet title={r.staff.name} onClose={onClose}>
      <p className="small muted" style={{ wordBreak: 'break-all' }}>{r.inviteLink}</p>
      <Button variant="whatsapp" block onClick={() => openWhatsApp(r.whatsapp.link)}>{t('sendWhatsApp')}</Button>
      <Button variant="ghost" onClick={onClose}>{t('done')}</Button>
    </Sheet>
  );
}

function RoleAndProps({ role, setRole, pids, setPids }: { role: Role; setRole: (r: Role) => void; pids: number[]; setPids: (p: number[]) => void }) {
  const t = useT();
  const s = useSession();
  const { properties } = useScope();
  const roles: Role[] = can.owner(s?.role) ? ['MANAGER', 'CARETAKER', 'COOK'] : ['CARETAKER', 'COOK'];
  return (
    <>
      <Field label={t('role')}><Select value={role} onChange={(e) => setRole(e.target.value as Role)}>{roles.map((r) => <option key={r} value={r}>{t(`role_${r}`)}</option>)}</Select></Field>
      <Field label={t('properties')}>
        <div className="col" style={{ gap: 6 }}>
          {properties.map((p) => <Check key={p.id} label={p.name} checked={pids.includes(p.id)} onChange={(v) => setPids(v ? [...pids, p.id] : pids.filter((x) => x !== p.id))} />)}
        </div>
      </Field>
    </>
  );
}

function InviteSheet({ onClose }: { onClose: () => void }) {
  const t = useT();
  const inv = useInvalidate();
  const { one } = useScope();
  const [name, setName] = useState('');
  const [mobile, setMobile] = useState('');
  const [role, setRole] = useState<Role>('CARETAKER');
  const [pids, setPids] = useState<number[]>(one ? [one] : []);
  useEffect(() => { if (!pids.length && one) setPids([one]); }, [one]); // eslint-disable-line react-hooks/exhaustive-deps
  const m = useMutation({ mutationFn: () => api.invite({ name, mobile, role, propertyIds: pids }), onSuccess: () => inv('staff') });
  if (m.data) return <SentLink r={m.data} onClose={onClose} />;
  return (
    <Sheet title={t('inviteStaff')} onClose={onClose}>
      <Field label={t('name')}><Input value={name} onChange={(e) => setName(e.target.value)} autoFocus /></Field>
      <Field label={t('mobile')}><Input inputMode="tel" value={mobile} onChange={(e) => setMobile(e.target.value)} /></Field>
      <RoleAndProps role={role} setRole={setRole} pids={pids} setPids={setPids} />
      {m.error && <ErrorBox error={m.error} />}
      <Button block busy={m.isPending} disabled={!name || !mobile || !pids.length} onClick={() => m.mutate()}>{t('send')}</Button>
    </Sheet>
  );
}

function MemberSheet({ m: member, onClose }: { m: StaffMember; onClose: () => void }) {
  const t = useT();
  const inv = useInvalidate();
  const [role, setRole] = useState<Role>(member.role);
  const [pids, setPids] = useState<number[]>(member.propertyIds);
  const save = useMutation({ mutationFn: (b: { role?: Role; propertyIds?: number[]; active?: boolean }) => api.update(member.id, b), onSuccess: () => { inv('staff'); onClose(); } });
  const link = useMutation({ mutationFn: () => (member.pinSet ? api.resetPin(member.id) : api.reinvite(member.id)), onSuccess: () => inv('staff') });
  if (link.data) return <SentLink r={link.data} onClose={onClose} />;
  return (
    <Sheet title={member.name} onClose={onClose}>
      <RoleAndProps role={role} setRole={setRole} pids={pids} setPids={setPids} />
      {(save.error || link.error) && <ErrorBox error={save.error ?? link.error} />}
      <Button block busy={save.isPending} disabled={!pids.length} onClick={() => save.mutate({ role, propertyIds: pids })}>{t('save')}</Button>
      <div className="grid2">
        <Button variant="secondary" busy={link.isPending} onClick={() => link.mutate()}>{member.pinSet ? t('resetPin') : t('inviteStaff')}</Button>
        <Button variant={member.active ? 'danger' : 'secondary'} onClick={() => save.mutate({ active: !member.active })}>{member.active ? t('deactivate') : t('activate')}</Button>
      </div>
    </Sheet>
  );
}
