// Solid icon set: Phosphor Icons "fill" weight (MIT). Small navigation glyphs (chevrons,
// close, plus, check, search, up/download) use the "bold" weight, which reads cleaner
// than a filled shape at 16–22px. Paths are generated into icon-paths.ts by
// scripts/gen-icons.mjs: inline SVG, no icon font, no network, ~4 KB gzipped.
import type { ReactElement } from 'react';
import { ICON_PATHS } from './icon-paths';

type Name = keyof typeof ICON_PATHS;

const svg = (paths: readonly string[]): ReactElement => (
  <svg viewBox="0 0 256 256" width="22" height="22" fill="currentColor" aria-hidden="true" focusable="false">
    {paths.map((d, i) => <path key={i} d={d} />)}
  </svg>
);

export const Icon = Object.fromEntries(
  (Object.keys(ICON_PATHS) as Name[]).map((k) => [k, svg(ICON_PATHS[k])]),
) as Record<Name, ReactElement>;
