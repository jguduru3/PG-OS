import { useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { http, qs } from '@/core/api/http';
import type { Page, RequestEvent, RequestStatus, ServiceRequest, WaMessage } from '@/core/api/types';
import { date, openWhatsApp } from '@/core/format';
import { useT } from '@/core/i18n';
import { Async, AuthedImage, Badge, Button, Card, Chips, Empty, ErrorBox, ListRow, PageHeader, Sheet, type Tone } from '@/shared/ui/components';
import { useInvalidate, useScope } from '@/features/common/api';

const api = {
  list: (pid: number | null, st: RequestStatus | '') => http.get<Page<ServiceRequest>>('/api/requests' + qs({ propertyId: pid, status: st, size: 100 })),
  move: (id: number, action: 'start' | 'done' | 'reopen') => http.post<ServiceRequest>(`/api/requests/${id}/${action}`),
  history: (id: number) => http.get<RequestEvent[]>(`/api/requests/${id}/history`),
  reply: (id: number) => http.get<WaMessage>(`/api/requests/${id}/reply`),
};
export const reqTone: Record<RequestStatus, Tone> = { OPEN: 'bad', IN_PROGRESS: 'warn', DONE: 'ok' };

export function RequestsPage() {
  const t = useT();
  const { propertyId } = useScope();
  const [st, setSt] = useState<RequestStatus | ''>('OPEN');
  const [open, setOpen] = useState<ServiceRequest>();
  const q = useQuery({ queryKey: ['requests', propertyId, st], queryFn: () => api.list(propertyId, st) });
  return (
    <div className="page">
      <PageHeader title={t('navRequests')} />
      <Chips value={st} onChange={setSt} options={[{ value: 'OPEN', label: t('st_OPEN') }, { value: 'IN_PROGRESS', label: t('st_IN_PROGRESS') }, { value: 'DONE', label: t('st_DONE') }, { value: '', label: t('all') }]} />
      <Async q={q}>
        {(d) => (
          <Card flush>
            {d.items.length === 0 ? <Empty /> : (
              <div className="list">
                {d.items.map((r) => (
                  <ListRow key={r.id} title={`${t(`req_${r.category}`)} · ${r.tenantName}`} sub={`${r.room ?? ''} · ${date(r.createdAt, t.lang)} · ${r.description}`}
                    right={<Badge tone={reqTone[r.status]}>{t(`st_${r.status}`)}</Badge>} onClick={() => setOpen(r)} />
                ))}
              </div>
            )}
          </Card>
        )}
      </Async>
      {open && <RequestSheet r={open} onClose={() => setOpen(undefined)} />}
    </div>
  );
}

function RequestSheet({ r, onClose }: { r: ServiceRequest; onClose: () => void }) {
  const t = useT();
  const inv = useInvalidate();
  const [cur, setCur] = useState(r);
  const hist = useQuery({ queryKey: ['requests', r.id, 'history', cur.status], queryFn: () => api.history(r.id) });
  const m = useMutation({ mutationFn: (a: 'start' | 'done' | 'reopen') => api.move(r.id, a), onSuccess: (x) => { setCur(x); inv('requests', 'dashboard'); } });
  return (
    <Sheet title={`${t(`req_${cur.category}`)} · ${cur.tenantName}`} onClose={onClose}>
      <div className="row"><Badge tone={reqTone[cur.status]}>{t(`st_${cur.status}`)}</Badge><span className="muted small">{cur.room}</span></div>
      <p style={{ margin: 0 }}>{cur.description}</p>
      {cur.hasPhoto && <AuthedImage path={`/api/requests/${cur.id}/photo`} alt={t('photo')} />}
      {m.error && <ErrorBox error={m.error} />}
      <div className="grid2">
        {cur.status === 'OPEN' && <Button busy={m.isPending} onClick={() => m.mutate('start')}>{t('startWork')}</Button>}
        {cur.status !== 'DONE' && <Button busy={m.isPending} onClick={() => m.mutate('done')}>{t('finishWork')}</Button>}
        {cur.status === 'DONE' && <Button variant="secondary" busy={m.isPending} onClick={() => m.mutate('reopen')}>{t('reopen')}</Button>}
        <Button variant="whatsapp" onClick={async () => openWhatsApp((await api.reply(cur.id)).link)}>{t('replyWhatsApp')}</Button>
      </div>
      <h3>{t('history')}</h3>
      <Async q={hist}>{(ev) => <div className="col" style={{ gap: 4 }}>{ev.map((e, i) => <div key={i} className="small">{date(e.at, t.lang)} · {t(`st_${e.status}`)}</div>)}</div>}</Async>
    </Sheet>
  );
}
