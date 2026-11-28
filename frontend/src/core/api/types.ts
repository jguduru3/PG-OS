// DTOs exactly as the backend returns them (null fields are omitted).
import type { Role } from '../auth/session';

export type Lang = 'en' | 'te' | 'hi';
export type Feature = 'FOOD' | 'WISHES' | 'ID_REGISTER' | 'MULTI_PROPERTY' | 'GST_INVOICING' | 'OFFERS';
export type InvoiceStatus = 'UNPAID' | 'PARTIAL' | 'PENDING_CONFIRMATION' | 'PAID';
export type Meal = 'BREAKFAST' | 'LUNCH' | 'DINNER';
export type RequestStatus = 'OPEN' | 'IN_PROGRESS' | 'DONE';
export type RequestCategory = 'WATER' | 'ELECTRICITY' | 'WIFI' | 'CLEANING' | 'FOOD' | 'OTHER';
export type ExpenseCategory = 'LEASE' | 'FOOD' | 'SALARY' | 'ELECTRICITY' | 'WATER' | 'INTERNET' | 'MAINTENANCE' | 'CLEANING' | 'OTHER';

export interface Page<T> { items: T[]; page: number; size: number; total: number }
export interface WaMessage { phone?: string; text: string; link: string }
export interface AuthResult { token: string; expiresAt: string; userId: number; orgId: number; role: Role; name: string }

export interface Settings {
  id: number; name: string; brandName: string; language: Lang; logoUrl?: string; brandColor: string;
  upiId?: string; whatsappNumber?: string; landlordName?: string; landlordPan?: string; features: Record<Feature, boolean>;
}
export interface Property { id: number; name: string; address?: string; upiId?: string; gstNumber?: string }

export type BedStatus = 'EMPTY' | 'OCCUPIED' | 'NOTICE';
export interface BedTile { bedId: number; label: string; monthlyRent: number; status: BedStatus; tenantId?: number; tenantName?: string; rentUnpaid: boolean; moveOutDate?: string }
export interface RoomBoard { roomId: number; room: string; floor?: string; beds: BedTile[] }
export interface Board { propertyId: number; total: number; occupied: number; onNotice: number; empty: number; rooms: RoomBoard[] }
export interface EmptyBed { bedId: number; propertyId: number; property: string; room: string; label: string; monthlyRent: number }

export type TenantStatus = 'ACTIVE' | 'NOTICE' | 'LEFT';
export interface Tenant {
  id: number; propertyId: number; bedId?: number; room?: string; bed?: string; name: string; phone: string; language: Lang;
  dateOfBirth?: string; moveInDate: string; noticeDate?: string; moveOutDate?: string; status: TenantStatus;
  monthlyRent: number; depositAmount: number; depositRefunded: boolean; mealsEnabled: boolean; idVerified: boolean;
  rentStatus: InvoiceStatus | 'NO_INVOICE'; currentDue?: number; currentInvoiceId?: number;
}
export interface ImportResult { rows: number; valid: number; errors: { row: number; column: string; problem: string }[]; committed: boolean; added: number }

export interface InvoiceRow {
  id: number; tenantId: number; tenantName: string; phone: string; room?: string; bed?: string; period: string;
  amount: number; paidAmount: number; dueDate: string; status: InvoiceStatus; daysLate: number;
}
export interface Receipt { id: number; receiptNo: string; fy: string; seq: number; paymentId: number; tenantId: number; amount: number; issuedAt: string }
export interface PaymentResult { paymentId: number; invoiceId: number; invoiceStatus: InvoiceStatus; paidAmount: number; remaining: number; receipt: Receipt; whatsapp: WaMessage }
export interface PendingClaim { paymentId: number; invoiceId: number; tenantId: number; tenantName: string; room?: string; amount: number; reference?: string; claimedAt: string }
export interface ReceiptRow { id: number; receiptNo: string; issuedAt: string; amount: number; period: string }
export interface Hra { fy: string; tenantName: string; months: { period: string; paid: number }[]; total: number; panRequired: boolean; panMissing: boolean }

export interface Plates { propertyId: number; date: string; eaters: number; breakfast: number; lunch: number; dinner: number }
export interface MenuDay { dayOfWeek: number; breakfast?: string; lunch?: string; dinner?: string }
export interface FoodCost { purchases: number; platesServed: number; costPerPlate: number }
export interface Purchase { id: number; date: string; item: string; amount: number; recordedBy: string }

export interface Expense { id: number; propertyId: number; category: ExpenseCategory; details?: string; amount: number; spentOn: string; recordedByName: string }

export interface ServiceRequest {
  id: number; propertyId: number; tenantId: number; tenantName: string; room?: string; category: RequestCategory;
  description: string; hasPhoto: boolean; status: RequestStatus; createdAt: string; updatedAt: string;
}
export interface RequestEvent { status: RequestStatus; actorType: string; at: string }

export interface Wish { type: string; tenantId: number; tenantName: string; occasion: string; whatsapp: WaMessage }
export interface WishesToday { date: string; birthdays: Wish[]; festivals: string[]; festivalWishes: Wish[] }
export interface FestivalSetting { code: string; name: string; nextDate?: string; enabled: boolean }

export interface StaffMember { id: number; name: string; mobile: string; role: Role; active: boolean; pinSet: boolean; propertyIds: number[] }
export interface InviteResult { staff: StaffMember; inviteLink: string; whatsapp: WaMessage; expiresAt: string }

export interface LateTenant { tenantId: number; invoiceId: number; name: string; room?: string; due: number; daysLate: number }
export interface Dashboard {
  date: string;
  rent: { invoiced: number; collected: number; due: number; lateCount: number };
  needsYou: { paymentsToConfirm: number; overdue: LateTenant[]; birthdaysToday: number; openRequests: number; emptyBeds: number; movingOutThisWeek: number; idsToVerify: number };
  dailySummary: WaMessage;
}
export interface Insights {
  asOf: string;
  keyNumbers: { key: 'collectionRatePct' | 'occupancyPct' | 'profit' | 'avgDaysToCollect'; value: number; lastMonth: number; change: number }[];
  spendingByCategory: Record<string, number>;
  unpaidByAge: Record<string, number>;
  properties: { propertyId: number; name: string; beds: number; occupied: number; occupancyPct: number; invoiced: number; collected: number; expenses: number }[];
  findings: string[];
}
export interface RegisterRow { tenantId: number; name: string; phone: string; room?: string; bed?: string; moveIn: string; status: string; idType?: string; idMasked?: string; address?: string }

// ---- tenant app ----
export interface TenantMe {
  id: number; name: string; language: Lang; room?: string; bed?: string; monthlyRent: number; depositHeld: number; status: TenantStatus;
  moveOutDate?: string; pgName: string; brandColor: string; logoUrl?: string; pgPhone?: string; rentStatus: InvoiceStatus | 'NO_INVOICE';
  due?: number; currentInvoiceId?: number; birthdayWish?: string; features: Record<Feature, boolean>;
  phone: string; moveInDate: string; mealsEnabled: boolean; upiId?: string;
}
export interface MyInvoice { id: number; period: string; amount: number; paid: number; dueDate: string; status: InvoiceStatus; upiLink?: string }
export interface MySkip { date: string; meal: Meal }

// ---- demo-layout additions ----
export interface RentSummary {
  month: string; paidCount: number; paidAmount: number; dueCount: number; dueAmount: number;
  overdueCount: number; overdueAmount: number; claimCount: number; expected: number; collected: number;
}
export interface OrgReceipt { id: number; receiptNo: string; issuedAt: string; amount: number; period: string; tenantId: number; tenantName: string; room?: string; method: string }
export interface MonthPoint { month: string; expected: number; collected: number; expenses: number }
export interface AuditEntry { id: number; actorType: string; actorId?: number; actorName?: string; action: string; entity: string; entityId?: number; details?: string; at: string }
export interface Offer { id: number; title: string; category: string; details?: string; consented: boolean }
