import { useState } from 'react';
import type { PaymentResult } from '@/core/api/types';
import { inr, openWhatsApp } from '@/core/format';
import { useT } from '@/core/i18n';
import { Button, Chips, ErrorBox, Field, Input, Sheet, errorMessage, useToast } from '@/shared/ui/components';
import { DocViewer } from '@/shared/ui/components';
import { rentApi, useRentMutation, type PayMethod } from './api';

/** Staff records a payment (cash, UPI seen on their phone, bank), then sends the receipt. */
export function MarkPaidSheet({ invoiceId, name, due, onClose }: { invoiceId: number; name: string; due: number; onClose: () => void }) {
  const t = useT();
  const toast = useToast();
  const [amount, setAmount] = useState(String(due));
  const [method, setMethod] = useState<PayMethod>('UPI');
  const [ref, setRef] = useState('');
  const [result, setResult] = useState<PaymentResult>();
  const [showReceipt, setShowReceipt] = useState(false);
  const m = useRentMutation((a: { amount: number; method: PayMethod; reference?: string }) => rentApi.markPaid(invoiceId, a));

  if (result) {
    return (
      <Sheet title={t('receiptReady')} onClose={onClose}>
        <p><b>{result.receipt.receiptNo}</b> · {inr(result.receipt.amount)} · {name}</p>
        {result.remaining > 0 && <p className="muted">{t('due')}: {inr(result.remaining)}</p>}
        <Button variant="whatsapp" block onClick={() => openWhatsApp(result.whatsapp.link)}>{t('sendWhatsApp')}</Button>
        {showReceipt ? <DocViewer path={`/api/receipts/${result.receipt.id}/html`} />
          : <Button variant="secondary" block onClick={() => setShowReceipt(true)}>{t('receipts')}</Button>}
        <Button variant="ghost" onClick={onClose}>{t('done')}</Button>
      </Sheet>
    );
  }
  return (
    <Sheet title={`${t('markPaid')} · ${name}`} onClose={onClose}>
      <Field label={t('amount')} hint={`${t('fullAmount')}: ${inr(due)}`}>
        <Input type="number" inputMode="decimal" min={1} max={due} value={amount} onChange={(e) => setAmount(e.target.value)} />
      </Field>
      <Field label={t('method')}>
        <Chips value={method} onChange={setMethod} options={[{ value: 'UPI', label: t('upi') }, { value: 'CASH', label: t('cash') }, { value: 'BANK', label: t('bank') }]} />
      </Field>
      {method !== 'CASH' && <Field label={t('reference')}><Input value={ref} maxLength={60} onChange={(e) => setRef(e.target.value)} /></Field>}
      {m.error && <ErrorBox error={m.error} />}
      <Button block busy={m.isPending} onClick={() => m.mutate({ amount: Number(amount), method, reference: ref || undefined }, {
        onSuccess: setResult, onError: (e) => toast(errorMessage(e), true),
      })}>{t('markPaid')} {inr(Number(amount))}</Button>
    </Sheet>
  );
}
