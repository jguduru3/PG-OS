import { Navigate, useParams } from 'react-router-dom';
import { useSession } from '@/core/auth/session';
import { DocViewer, PageHeader } from '@/shared/ui/components';
import { useT } from '@/core/i18n';

/** Receipt link sent on WhatsApp (/receipts/:id): opens for the tenant or staff who is signed in. */
export function ReceiptRoute() {
  const t = useT();
  const { id } = useParams();
  const s = useSession();
  if (!s) return <Navigate to="/login" replace />;
  const path = s.role === 'TENANT' ? `/api/tenant-app/receipts/${id}/html` : `/api/receipts/${id}/html`;
  return <div className="page" style={{ maxWidth: 760, margin: '0 auto' }}><PageHeader back title={t('receipts')} /><DocViewer path={path} /></div>;
}
