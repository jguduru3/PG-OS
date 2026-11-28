declare global {
  interface Window { __PGC_CONFIG__?: { apiUrl?: string } }
}

/** API base URL from runtime config (public/config.js). Empty string = same origin. */
export const API_URL: string = (window.__PGC_CONFIG__?.apiUrl ?? '').replace(/\/$/, '');
