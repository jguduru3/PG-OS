// Turns audit-log entries into short sentences for the activity feed.
import type { AuditEntry } from '@/core/api/types';
import { inr } from '@/core/format';

export function describe(e: AuditEntry): string {
  let d: Record<string, unknown> = {};
  try { d = e.details ? JSON.parse(e.details) : {}; } catch { /* plain text */ }
  const who = e.actorName ?? 'Someone';
  const amt = d.amount !== undefined ? inr(Number(d.amount)) : '';
  switch (e.action) {
    case 'PAYMENT_MARKED_PAID': return `${who} recorded a payment, ${amt}${d.receipt ? ` · ${d.receipt}` : ''}`;
    case 'PAYMENT_CONFIRMED': return `${who} confirmed a payment, ${amt}`;
    case 'PAYMENT_CLAIMED': return `${who} said they’ve paid ${amt}`;
    case 'PAYMENT_REJECTED': return `${who} marked a payment as not received`;
    case 'TENANT_ADDED': return `${who} added a tenant`;
    case 'TENANT_MOVED_OUT': return `${who} moved a tenant out`;
    case 'TENANT_NOTICE': return `${who} recorded a notice to move out`;
    case 'EXPENSE_ADDED': return `${who} added an expense, ${amt}`;
    case 'FOOD_PURCHASE_ADDED': return `${who} added a food purchase, ${amt}`;
    case 'MENU_UPDATED': return `${who} updated the menu`;
    case 'REQUEST_RAISED': return `${who} raised a request`;
    case 'REQUEST_IN_PROGRESS': return `${who} started work on a request`;
    case 'REQUEST_DONE': return `${who} finished a request`;
    case 'ID_VERIFIED': return `${who} verified an ID`;
    case 'STAFF_INVITED': return `${who} invited a staff member`;
    case 'STAFF_PIN_RESET': return `${who} reset a staff PIN`;
    case 'SETTINGS_UPDATED': return `${who} updated settings`;
    case 'PROPERTY_CREATED': return `${who} added a PG`;
    case 'ROOM_CREATED': return `${who} added a room`;
    case 'POLICE_REGISTER_VIEWED': return `${who} opened the police register`;
    case 'ORG_REGISTERED': return `${who} set up the PG`;
    default: return `${who}: ${e.action.toLowerCase().replace(/_/g, ' ')}`;
  }
}

export function when(iso: string): string {
  const d = new Date(iso);
  const today = new Date();
  const time = d.toLocaleTimeString('en-IN', { hour: 'numeric', minute: '2-digit' });
  if (d.toDateString() === today.toDateString()) return `Today, ${time}`;
  return `${d.toLocaleDateString('en-IN', { day: 'numeric', month: 'short' })}, ${time}`;
}
