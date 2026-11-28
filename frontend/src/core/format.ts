import type { Lang } from './api/types';

const LOCALE: Record<Lang, string> = { en: 'en-IN', te: 'te-IN', hi: 'hi-IN' };

/** ₹ with Indian grouping (₹1,23,456). */
export function inr(v: number | undefined | null): string {
  const n = Math.round(Number(v ?? 0));
  return '₹' + n.toLocaleString('en-IN');
}

export function date(iso: string | undefined, lang: Lang = 'en'): string {
  if (!iso) return '';
  const d = new Date(iso.length === 10 ? iso + 'T00:00:00' : iso);
  return d.toLocaleDateString(LOCALE[lang], { day: 'numeric', month: 'short', year: 'numeric' });
}

export function month(iso: string, lang: Lang = 'en'): string {
  const d = new Date(iso.slice(0, 7) + '-01T00:00:00');
  return d.toLocaleDateString(LOCALE[lang], { month: 'long', year: 'numeric' });
}

/** Today in India (the business clock), as yyyy-mm-dd. */
export function todayIST(offsetDays = 0): string {
  const d = new Date(Date.now() + offsetDays * 86400000);
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata' }).format(d);
}

export function currentMonth(): string { return todayIST().slice(0, 7); }

/** Indian financial year label for today, e.g. 2026-27. */
export function currentFy(): string {
  const [y, m] = todayIST().split('-').map(Number);
  const start = m >= 4 ? y : y - 1;
  return `${start}-${String((start + 1) % 100).padStart(2, '0')}`;
}

export function openWhatsApp(link: string) { window.open(link, '_blank', 'noopener'); }

export function downloadBlob(blob: Blob, filename: string) {
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url; a.download = filename; a.click();
  setTimeout(() => URL.revokeObjectURL(url), 2000);
}
