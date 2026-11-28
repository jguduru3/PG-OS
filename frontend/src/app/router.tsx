import type { ReactElement } from 'react';
import { createBrowserRouter, Navigate } from 'react-router-dom';
import { RequireStaff, RequireTenant, StaffHome } from './guards';
import { ReceiptRoute } from './ReceiptRoute';
import { StaffLayout } from '@/layouts/StaffLayout';
import { JoinPage, LoginPage, MagicLinkPage, RegisterPage } from '@/features/auth/AuthPages';
import { HomePage } from '@/features/home/HomePage';
import { BedsPage } from '@/features/beds/BedsPage';
import { TenantsPage } from '@/features/tenants/TenantsPage';
import { TenantDetailPage } from '@/features/tenants/TenantDetailPage';
import { ImportPage } from '@/features/tenants/ImportPage';
import { RentPage } from '@/features/rent/RentPage';
import { ReceiptsPage } from '@/features/receipts/ReceiptsPage';
import { FoodPage } from '@/features/food/FoodPage';
import { ExpensesPage } from '@/features/expenses/ExpensesPage';
import { RequestsPage } from '@/features/requests/RequestsPage';
import { WishesPage } from '@/features/wishes/WishesPage';
import { StaffPage } from '@/features/staff/StaffPage';
import { InsightsPage } from '@/features/insights/InsightsPage';
import { ActivityPage, AddonsPage, BrandingPage, LanguagePage, OffersPage, PaymentsPage, ProfilePage, PropertiesPage, RegisterPage as PoliceRegisterPage } from '@/features/settings/ProfilePages';
import { TenantFood, TenantHelp, TenantHome, TenantLayout, TenantProfile, TenantRent } from '@/tenant/TenantApp';

const RENT = ['OWNER', 'MANAGER', 'CARETAKER'] as const;
const MANAGE = ['OWNER', 'MANAGER'] as const;
const OWNER = ['OWNER'] as const;
const guard = (roles: readonly ('OWNER' | 'MANAGER' | 'CARETAKER' | 'COOK')[], el: ReactElement) => <RequireStaff roles={[...roles]}>{el}</RequireStaff>;

export const router = createBrowserRouter([
  // public
  { path: '/login', element: <LoginPage /> },
  { path: '/register', element: <RegisterPage /> },
  { path: '/join', element: <JoinPage /> },
  { path: '/t/:token', element: <MagicLinkPage /> },
  { path: '/receipts/:id', element: <ReceiptRoute /> },

  // owner & staff app
  {
    element: <RequireStaff><StaffLayout /></RequireStaff>,
    children: [
      { path: '/', element: <StaffHome>{guard(RENT, <HomePage />)}</StaffHome> },
      { path: '/rent', element: guard(RENT, <RentPage />) },
      { path: '/beds', element: guard(RENT, <BedsPage />) },
      { path: '/tenants', element: guard(RENT, <TenantsPage />) },
      { path: '/tenants/import', element: guard(MANAGE, <ImportPage />) },
      { path: '/tenants/:id', element: guard(RENT, <TenantDetailPage />) },
      { path: '/receipts', element: guard(RENT, <ReceiptsPage />) },
      { path: '/food', element: <FoodPage /> },
      { path: '/expenses', element: guard(RENT, <ExpensesPage />) },
      { path: '/requests', element: guard(RENT, <RequestsPage />) },
      { path: '/wishes', element: guard(RENT, <WishesPage />) },
      { path: '/staff', element: guard(MANAGE, <StaffPage />) },
      { path: '/insights', element: guard(MANAGE, <InsightsPage />) },
      { path: '/activity', element: guard(MANAGE, <ActivityPage />) },
      { path: '/police-register', element: guard(RENT, <PoliceRegisterPage />) },
      { path: '/offers', element: guard(OWNER, <OffersPage />) },
      { path: '/profile', element: <ProfilePage /> },
      { path: '/settings', element: <Navigate to="/profile" replace /> },
      { path: '/settings/branding', element: guard(OWNER, <BrandingPage />) },
      { path: '/settings/payments', element: guard(OWNER, <PaymentsPage />) },
      { path: '/settings/language', element: <LanguagePage /> },
      { path: '/settings/addons', element: guard(OWNER, <AddonsPage />) },
      { path: '/settings/properties', element: guard(MANAGE, <PropertiesPage />) },
      { path: '/more', element: <Navigate to="/profile" replace /> },
    ],
  },

  // tenant app
  {
    path: '/me',
    element: <RequireTenant><TenantLayout /></RequireTenant>,
    children: [
      { index: true, element: <TenantHome /> },
      { path: 'rent', element: <TenantRent /> },
      { path: 'food', element: <TenantFood /> },
      { path: 'help', element: <TenantHelp /> },
      { path: 'profile', element: <TenantProfile /> },
    ],
  },
  { path: '*', element: <Navigate to="/" replace /> },
]);
