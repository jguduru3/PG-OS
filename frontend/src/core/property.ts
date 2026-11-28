import { useSyncExternalStore } from 'react';

/** The property switcher: one PG, or null for "all PGs". Every screen follows it. */
const KEY = 'pgc.property';
const listeners = new Set<() => void>();
let selected: number | null = (() => { const v = localStorage.getItem(KEY); return v ? Number(v) : null; })();

export const propertyStore = {
  get: () => selected,
  set(id: number | null) {
    selected = id;
    try { id === null ? localStorage.removeItem(KEY) : localStorage.setItem(KEY, String(id)); } catch { /* ignore */ }
    listeners.forEach((l) => l());
  },
  subscribe(l: () => void) { listeners.add(l); return () => listeners.delete(l); },
};

export const useSelectedProperty = () => useSyncExternalStore(propertyStore.subscribe, propertyStore.get, propertyStore.get);
