import { useMutation, useQuery } from '@tanstack/react-query';
import { http, qs } from '@/core/api/http';
import type { InvoiceRow, InvoiceStatus, Page, PaymentResult, PendingClaim, WaMessage } from '@/core/api/types';
import { useInvalidate } from '@/features/common/api';

export type PayMethod = 'CASH' | 'UPI' | 'BANK';

export const rentApi = {
  invoices: (p: { propertyId: number | null; month?: string; status?: InvoiceStatus | ''; page?: number }) =>
    http.get<Page<InvoiceRow>>('/api/invoices' + qs({ propertyId: p.propertyId, month: p.month, status: p.status, page: p.page, size: 50 })),
  markPaid: (invoiceId: number, b: { amount?: number; method: PayMethod; reference?: string }) =>
    http.post<PaymentResult>(`/api/invoices/${invoiceId}/mark-paid`, b),
  pending: (propertyId: number | null) => http.get<PendingClaim[]>('/api/payments/pending' + qs({ propertyId })),
  confirm: (paymentId: number) => http.post<PaymentResult>(`/api/payments/${paymentId}/confirm`),
  reject: (paymentId: number, reason?: string) => http.post<void>(`/api/payments/${paymentId}/reject`, { reason }),
  remind: (invoiceId: number) => http.get<WaMessage>(`/api/invoices/${invoiceId}/remind`),
  remindAll: (propertyId: number | null) => http.get<WaMessage[]>('/api/invoices/reminders' + qs({ propertyId })),
  generate: (month: string) => http.post<{ created: number }>('/api/invoices/generate' + qs({ month })),
};

/** Every money change refreshes rent, tenants, beds and the dashboard. */
export function useRentMutation<A, R>(fn: (a: A) => Promise<R>) {
  const inv = useInvalidate();
  return useMutation({ mutationFn: fn, onSuccess: () => inv('invoices', 'pending', 'tenants', 'tenant', 'board', 'dashboard') });
}

export const usePending = (propertyId: number | null) =>
  useQuery({ queryKey: ['pending', propertyId], queryFn: () => rentApi.pending(propertyId) });
