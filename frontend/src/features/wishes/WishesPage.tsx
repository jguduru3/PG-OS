import { useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { http, qs } from '@/core/api/http';
import type { FestivalSetting, WishesToday } from '@/core/api/types';
import { date, openWhatsApp } from '@/core/format';
import { useT } from '@/core/i18n';
import { can, useSession } from '@/core/auth/session';
import { Async, Avatar, Button, Card, Empty, ListRow, PageHeader, Section, Switch } from '@/shared/ui/components';
import { useInvalidate, useScope } from '@/features/common/api';

const api = {
  today: (pid: number | null) => http.get<WishesToday>('/api/wishes/today' + qs({ propertyId: pid })),
  festivals: () => http.get<FestivalSetting[]>('/api/wishes/festivals'),
  toggle: (code: string, enabled: boolean) => http.put<void>(`/api/wishes/festivals/${code}` + qs({ enabled })),
};

export function WishesPage() {
  const t = useT();
  const s = useSession();
  const inv = useInvalidate();
  const { propertyId } = useScope();
  const today = useQuery({ queryKey: ['wishes', propertyId], queryFn: () => api.today(propertyId) });
  const fest = useQuery({ queryKey: ['wishes', 'festivals'], queryFn: api.festivals });
  const toggle = useMutation({ mutationFn: (a: { code: string; enabled: boolean }) => api.toggle(a.code, a.enabled), onSuccess: () => inv('wishes') });
  const [sent, setSent] = useState<Set<number | string>>(new Set());
  const send = (key: number | string, link: string) => { openWhatsApp(link); setSent(new Set(sent).add(key)); };
  return (
    <div className="page">
      <PageHeader title={t('navWishes')} />
      <Async q={today}>
        {(w) => (
          <>
            {w.birthdays.length === 0 && w.festivals.length === 0 && <Card><Empty>{t('noWishes')}</Empty></Card>}
            {w.birthdays.length > 0 && (
              <Section title={t('birthdaysToday')}>
                <Card flush><div className="list">{w.birthdays.map((b) => (
                  <ListRow key={b.tenantId} lead={<Avatar size="sm" name={b.tenantName} />} title={b.tenantName} sub={b.whatsapp.text}
                    right={<Button variant={sent.has(b.tenantId) ? 'secondary' : 'whatsapp'} onClick={() => send(b.tenantId, b.whatsapp.link)}>{sent.has(b.tenantId) ? '✓' : t('send')}</Button>} />
                ))}</div></Card>
              </Section>
            )}
            {w.festivals.length > 0 && (
              <Section title={`${t('festivalsToday')}: ${w.festivals.join(', ')}`}>
                <Card flush><div className="list">{w.festivalWishes.map((b) => (
                  <ListRow key={'f' + b.tenantId} title={b.tenantName}
                    right={<Button variant={sent.has('f' + b.tenantId) ? 'secondary' : 'whatsapp'} onClick={() => send('f' + b.tenantId, b.whatsapp.link)}>{sent.has('f' + b.tenantId) ? '✓' : t('send')}</Button>} />
                ))}</div></Card>
              </Section>
            )}
          </>
        )}
      </Async>
      <Section title={t('festivals')}>
        <Async q={fest}>
          {(list) => (
            <Card>
              <div className="col">
                {list.map((f) => (
                  <div key={f.code} className="row between">
                    {can.manage(s?.role)
                      ? <span className="row" style={{ gap: 12 }}><Switch label={f.name} checked={f.enabled} onChange={(v) => toggle.mutate({ code: f.code, enabled: v })} />{f.name}</span>
                      : <span>{f.name}</span>}
                    <span className="muted small">{f.nextDate ? date(f.nextDate, t.lang) : ''}</span>
                  </div>
                ))}
              </div>
            </Card>
          )}
        </Async>
      </Section>
    </div>
  );
}
