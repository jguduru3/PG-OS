import { http } from '@/core/api/http';
import type { AuthResult, Lang } from '@/core/api/types';
import { session } from '@/core/auth/session';

const remember = (r: AuthResult) => { session.set(r); return r; };

export const authApi = {
  login: (mobile: string, pin: string) => http.post<AuthResult>('/api/auth/login', { mobile, pin }).then(remember),
  register: (b: { pgName: string; ownerName: string; mobile: string; pin: string; language: Lang }) =>
    http.post<AuthResult>('/api/auth/register', b).then(remember),
  acceptInvite: (token: string, pin: string) => http.post<AuthResult>('/api/auth/accept-invite', { token, pin }).then(remember),
  tenant: (token: string) => http.post<AuthResult>('/api/auth/tenant', { token }).then(remember),
};
