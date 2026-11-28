import { useMutation, useQuery } from '@tanstack/react-query';
import { http, qs } from '@/core/api/http';
import type { ImportResult, Lang, Page, ReceiptRow, Tenant, WaMessage } from '@/core/api/types';
import { useInvalidate } from '@/features/common/api';

export type TenantFilter = 'ALL' | 'UNPAID' | 'ID_PENDING' | 'NOTICE' | 'LEFT';
export interface NewTenant { bedId: number; name: string; phone: string; language: Lang; dateOfBirth?: string; moveInDate?: string; monthlyRent?: number; depositAmount?: number; mealsEnabled: boolean }
export type IdType = 'AADHAAR' | 'PASSPORT' | 'DRIVING_LICENCE' | 'VOTER_ID' | 'PAN';

export const tenantsApi = {
  list: (p: { propertyId: number | null; filter: TenantFilter; page: number }) =>
    http.get<Page<Tenant>>('/api/tenants' + qs({ propertyId: p.propertyId, filter: p.filter, page: p.page, size: 50 })),
  search: (q: string, propertyId: number | null) => http.get<Tenant[]>('/api/tenants/search' + qs({ q, propertyId })),
  get: (id: number) => http.get<Tenant>(`/api/tenants/${id}`),
  create: (b: NewTenant) => http.post<Tenant>('/api/tenants', b),
  update: (id: number, b: Partial<Pick<Tenant, 'name' | 'phone' | 'language' | 'dateOfBirth' | 'monthlyRent' | 'depositAmount' | 'mealsEnabled'>>) => http.patch<Tenant>(`/api/tenants/${id}`, b),
  notice: (id: number, moveOutDate: string) => http.post<Tenant>(`/api/tenants/${id}/notice`, { moveOutDate }),
  moveOut: (id: number, b: { date?: string; depositRefunded: boolean }) => http.post<Tenant>(`/api/tenants/${id}/move-out`, b),
  appLink: (id: number) => http.post<{ link: string; whatsapp: WaMessage }>(`/api/tenants/${id}/app-link`),
  verifyId: (id: number, b: { idType: IdType; last4: string; address: string; consent: boolean }) => http.post<unknown>(`/api/tenants/${id}/id-verification`, b),
  receipts: (id: number) => http.get<ReceiptRow[]>(`/api/tenants/${id}/receipts`),
  importSheet: (propertyId: number, file: File, commit: boolean) => {
    const fd = new FormData(); fd.append('file', file);
    return http.post<ImportResult>('/api/tenants/import' + qs({ propertyId, commit }), fd);
  },
  exportSheet: (propertyId: number | null) => http.blob('/api/tenants/export' + qs({ propertyId })),
  template: () => http.blob('/api/tenants/import-template'),
};

export const useTenant = (id: number) => useQuery({ queryKey: ['tenant', id], queryFn: () => tenantsApi.get(id) });

export function useTenantMutation<A, R>(fn: (a: A) => Promise<R>) {
  const inv = useInvalidate();
  return useMutation({ mutationFn: fn, onSuccess: () => inv('tenant', 'tenants', 'board', 'emptyBeds', 'dashboard', 'invoices') });
}
