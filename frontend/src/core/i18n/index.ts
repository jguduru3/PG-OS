import { useSyncExternalStore } from 'react';
import type { Lang } from '../api/types';
import { en, type Dict } from './en';
import { te } from './te';
import { hi } from './hi';

const DICTS: Record<Lang, Partial<Dict>> = { en, te, hi };
const KEY = 'pgc.lang';
const listeners = new Set<() => void>();
let lang: Lang = (localStorage.getItem(KEY) as Lang) || 'en';

export const LANGS: { code: Lang; label: string }[] = [
  { code: 'en', label: 'English' }, { code: 'te', label: 'తెలుగు' }, { code: 'hi', label: 'हिन्दी' },
];

export const i18n = {
  get: () => lang,
  set(l: Lang) {
    if (l === lang) return;
    lang = l;
    try { localStorage.setItem(KEY, l); } catch { /* ignore */ }
    document.documentElement.lang = l;
    listeners.forEach((f) => f());
  },
  /** Use the PG's or tenant's language unless this device chose one explicitly. */
  setDefault(l: Lang) { if (!localStorage.getItem(KEY)) { lang = l; document.documentElement.lang = l; listeners.forEach((f) => f()); } },
  subscribe(f: () => void) { listeners.add(f); return () => listeners.delete(f); },
};

type StringKey = { [K in keyof Dict]: Dict[K] extends string ? K : never }[keyof Dict];

export function translate<K extends keyof Dict>(key: K, l: Lang = lang): Dict[K] {
  return (DICTS[l][key] ?? en[key]) as Dict[K];
}

/** Hook: re-renders on language change. `t('save')`, `t.days`. */
export function useT() {
  const l = useSyncExternalStore(i18n.subscribe, i18n.get, i18n.get);
  /** t('key') or t('key', { n: 3 }) — replaces {n} placeholders. */
  const t = (key: StringKey | string, vars?: Record<string, string | number>): string => {
    const v = (DICTS[l] as Record<string, unknown>)[key] ?? (en as Record<string, unknown>)[key];
    let s = typeof v === 'string' ? v : String(key);
    if (vars) for (const [k, val] of Object.entries(vars)) s = s.split(`{${k}}`).join(String(val));
    return s;
  };
  return Object.assign(t, { lang: l, days: translate('days', l) });
}
