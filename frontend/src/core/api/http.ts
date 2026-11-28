import { API_URL } from '../config';
import { session } from '../auth/session';

/** Error from the API's problem+json body; `code` is stable (e.g. BED_OCCUPIED). */
export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string, public fields?: Record<string, string>) {
    super(message);
  }
}

type Body = unknown;

async function request<T>(method: string, path: string, body?: Body, opts: { raw?: boolean } = {}): Promise<T> {
  const headers: Record<string, string> = {};
  const s = session.get();
  if (s) headers.Authorization = `Bearer ${s.token}`;
  let payload: BodyInit | undefined;
  if (body instanceof FormData) payload = body;
  else if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
    payload = JSON.stringify(body);
  }
  let res: Response;
  try {
    res = await fetch(API_URL + path, { method, headers, body: payload });
  } catch {
    throw new ApiError(0, 'NETWORK', 'No connection. Check the internet and try again.');
  }
  if (res.status === 401 && s && !path.startsWith('/api/auth/')) {
    session.set(null); // token expired or access removed
  }
  if (!res.ok) {
    let code = 'ERROR', detail = `Request failed (${res.status})`, fields: Record<string, string> | undefined;
    try {
      const p = await res.json();
      code = p.code ?? code;
      detail = p.detail ?? detail;
      fields = p.fields;
    } catch { /* not JSON */ }
    throw new ApiError(res.status, code, detail, fields);
  }
  if (opts.raw) return res as unknown as T;
  if (res.status === 204 || res.headers.get('content-length') === '0') return undefined as T;
  const type = res.headers.get('content-type') ?? '';
  return (type.includes('json') ? res.json() : res.text()) as Promise<T>;
}

export const http = {
  get: <T>(path: string) => request<T>('GET', path),
  post: <T>(path: string, body?: Body) => request<T>('POST', path, body),
  put: <T>(path: string, body?: Body) => request<T>('PUT', path, body),
  patch: <T>(path: string, body?: Body) => request<T>('PATCH', path, body),
  del: <T>(path: string) => request<T>('DELETE', path),
  /** Authenticated binary download (Excel, photos). */
  blob: async (path: string) => (await request<Response>('GET', path, undefined, { raw: true })).blob(),
  /** Authenticated HTML document (receipts, invoices, registers). */
  html: (path: string) => request<string>('GET', path),
};

export function qs(params: Record<string, string | number | boolean | undefined | null>): string {
  const p = Object.entries(params).filter(([, v]) => v !== undefined && v !== null && v !== '');
  return p.length ? '?' + p.map(([k, v]) => `${encodeURIComponent(k)}=${encodeURIComponent(String(v))}`).join('&') : '';
}
