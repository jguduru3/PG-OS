import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { http, qs } from '@/core/api/http';
import type { OrgReceipt, Page } from '@/core/api/types';
import { currentMonth, date, inr, month as fmtMonth } from '@/core/format';
import { useT } from '@/core/i18n';
import { AppHeader, Async, Button, Card, DocViewer, Empty, Icon, Input, LeadIcon, ListRow, Sheet } from '@/shared/ui/components';
import { useScope } from '@/features/common/api';
import { PropertyChip } from '@/layouts/StaffLayout';

/** Every receipt issued, numbered per financial year, newest first. */
export function ReceiptsPage() {
  const t = useT();
  const { propertyId } = useScope();
  const [month, setMonth] = useState(currentMonth());
  const [page, setPage] = useState(0);
  const [open, setOpen] = useState<OrgReceipt>();
  const q = useQuery({ queryKey: ['receipts', propertyId, month, page], queryFn: () => http.get<Page<OrgReceipt>>('/api/receipts' + qs({ propertyId, month, page, size: 50 })) });
  return (
    <>
      <AppHeader title={t('receipts')} right={<PropertyChip />}>
        <Input type="month" value={month} onChange={(e) => { setMonth(e.target.value); setPage(0); }} aria-label={t('month')} />
      </AppHeader>
      <div className="page">
        <Async q={q} skeleton={300}>
          {(d) => (
            <>
              <div className="row between small"><span className="muted">{fmtMonth(month + '-01', t.lang)} · {d.total}</span><b className="num">{inr(d.items.reduce((a, r) => a + r.amount, 0))}</b></div>
              <Card flush>
                {d.items.length === 0 ? <Empty /> : (
                  <div className="list">
                    {d.items.map((r) => (
                      <ListRow key={r.id} lead={<LeadIcon icon={Icon.receipt} tone="ok" />} title={r.tenantName}
                        sub={`${r.receiptNo} · ${date(r.issuedAt, t.lang)} · ${r.method}`} right={<b className="num">{inr(r.amount)}</b>} onClick={() => setOpen(r)} />
                    ))}
                  </div>
                )}
              </Card>
              {d.total > d.size && (
                <div className="row between">
                  <Button variant="secondary" size="sm" disabled={page === 0} onClick={() => setPage(page - 1)}>{t('back')}</Button>
                  <Button variant="secondary" size="sm" disabled={(page + 1) * d.size >= d.total} onClick={() => setPage(page + 1)}>{t('next')}</Button>
                </div>
              )}
            </>
          )}
        </Async>
      </div>
      {open && <Sheet title={open.receiptNo} onClose={() => setOpen(undefined)}><DocViewer path={`/api/receipts/${open.id}/html`} /></Sheet>}
    </>
  );
}
