// Data shared by many screens: settings (brand, add-ons) and the PG list.
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { http } from '@/core/api/http';
import type { Property, Settings } from '@/core/api/types';
import { useSelectedProperty } from '@/core/property';

export const keys = {
  settings: ['settings'] as const,
  properties: ['properties'] as const,
};

export const useSettings = () => useQuery({ queryKey: keys.settings, queryFn: () => http.get<Settings>('/api/settings'), staleTime: 60_000 });
export const useProperties = () => useQuery({ queryKey: keys.properties, queryFn: () => http.get<Property[]>('/api/properties'), staleTime: 60_000 });

/** Selected property if still valid, else null (= all). For screens that need one PG, falls back to the first. */
export function useScope() {
  const selected = useSelectedProperty();
  const props = useProperties();
  const list = props.data ?? [];
  const valid = selected !== null && list.some((p) => p.id === selected) ? selected : null;
  return { propertyId: valid, one: valid ?? list[0]?.id ?? null, properties: list, loading: props.isLoading, error: props.error, refetch: props.refetch };
}

export function useInvalidate() {
  const qc = useQueryClient();
  return (...prefixes: string[]) => Promise.all(prefixes.map((p) => qc.invalidateQueries({ queryKey: [p] })));
}
