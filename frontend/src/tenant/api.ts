import { useQuery } from '@tanstack/react-query';
import { http, qs } from '@/core/api/http';
import type { Meal, MenuDay, MyInvoice, MySkip, ReceiptRow, RequestCategory, RequestEvent, ServiceRequest, TenantMe } from '@/core/api/types';

/** Tenant app endpoints: every call is pinned to the signed-in tenant by the server. */
export const tenantApi = {
  me: () => http.get<TenantMe>('/api/tenant-app/me'),
  invoices: () => http.get<MyInvoice[]>('/api/tenant-app/invoices'),
  claim: (invoiceId: number, reference?: string) => http.post<{ paymentId: number; status: string }>(`/api/tenant-app/invoices/${invoiceId}/claim`, { reference }),
  receipts: () => http.get<ReceiptRow[]>('/api/tenant-app/receipts'),
  menu: () => http.get<MenuDay[]>('/api/tenant-app/menu'),
  skips: () => http.get<MySkip[]>('/api/tenant-app/meals/skips'),
  setMeal: (date: string, meal: Meal, skip: boolean) => http.put<unknown>('/api/tenant-app/meals', { date, meal, skip }),
  requests: () => http.get<ServiceRequest[]>('/api/tenant-app/requests'),
  raise: (category: RequestCategory, description: string, photo?: File) => {
    const fd = new FormData();
    fd.append('category', category); fd.append('description', description);
    if (photo) fd.append('photo', photo);
    return http.post<ServiceRequest>('/api/tenant-app/requests', fd);
  },
  history: (id: number) => http.get<RequestEvent[]>(`/api/tenant-app/requests/${id}/history`),
  hraPath: (fy: string) => '/api/tenant-app/hra/html' + qs({ fy }),
};

export const useMe = () => useQuery({ queryKey: ['me'], queryFn: tenantApi.me, staleTime: 30_000 });
