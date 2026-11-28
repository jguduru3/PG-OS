import { useSyncExternalStore } from 'react';

/** Who is signed in on this device. Staff and tenant sessions are separate. */
export type Role = 'OWNER' | 'MANAGER' | 'CARETAKER' | 'COOK' | 'TENANT';

export interface Session {
  token: string;
  expiresAt: string;
  userId: number;
  orgId: number;
  role: Role;
  name: string;
}

const KEY = 'pgc.session';
const listeners = new Set<() => void>();
let current: Session | null = read();

function read(): Session | null {
  try {
    const raw = localStorage.getItem(KEY);
    if (!raw) return null;
    const s = JSON.parse(raw) as Session;
    return new Date(s.expiresAt).getTime() > Date.now() ? s : null;
  } catch {
    return null;
  }
}

export const session = {
  get: () => current,
  set(s: Session | null) {
    current = s;
    try {
      if (s) localStorage.setItem(KEY, JSON.stringify(s));
      else localStorage.removeItem(KEY);
    } catch { /* private mode: keep in memory */ }
    listeners.forEach((l) => l());
  },
  subscribe(l: () => void) {
    listeners.add(l);
    return () => listeners.delete(l);
  },
};

export function useSession(): Session | null {
  return useSyncExternalStore(session.subscribe, session.get, session.get);
}

export const isStaff = (s: Session | null) => !!s && s.role !== 'TENANT';
export const can = {
  manage: (r?: Role) => r === 'OWNER' || r === 'MANAGER',
  rent: (r?: Role) => r === 'OWNER' || r === 'MANAGER' || r === 'CARETAKER',
  owner: (r?: Role) => r === 'OWNER',
};
