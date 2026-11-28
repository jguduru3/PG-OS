import type { ReactNode } from 'react';
import { Navigate, useLocation } from 'react-router-dom';
import { isStaff, useSession, type Role } from '@/core/auth/session';

/** Staff-only area; optional role allow-list. Tenants are sent to their own app. */
export function RequireStaff({ children, roles }: { children: ReactNode; roles?: Role[] }) {
  const s = useSession();
  const loc = useLocation();
  if (!s) return <Navigate to="/login" replace state={{ from: loc.pathname }} />;
  if (s.role === 'TENANT') return <Navigate to="/me" replace />;
  if (roles && !roles.includes(s.role)) return <Navigate to={s.role === 'COOK' ? '/food' : '/'} replace />;
  return <>{children}</>;
}

export function RequireTenant({ children }: { children: ReactNode }) {
  const s = useSession();
  if (!s || isStaff(s)) return <Navigate to="/login" replace />;
  return <>{children}</>;
}

/** Cooks land on food; everyone else on the owner home. */
export function StaffHome({ children }: { children: ReactNode }) {
  const s = useSession();
  return s?.role === 'COOK' ? <Navigate to="/food" replace /> : <>{children}</>;
}
