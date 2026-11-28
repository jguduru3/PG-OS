import {
  cloneElement, createContext, isValidElement, useCallback, useContext, useEffect, useId, useRef, useState,
  type ButtonHTMLAttributes, type ComponentProps, type ReactElement, type ReactNode,
} from 'react';
import { useNavigate } from 'react-router-dom';
import { ApiError, http } from '@/core/api/http';
import { useT } from '@/core/i18n';
import { Icon } from './icons';

export { Icon };

// ---------- buttons ----------
type BtnProps = ButtonHTMLAttributes<HTMLButtonElement> & {
  variant?: 'primary' | 'secondary' | 'soft' | 'ghost' | 'danger' | 'whatsapp' | 'onhero' | 'onhero-ghost';
  size?: 'sm'; block?: boolean; busy?: boolean; icon?: ReactNode;
};
export function Button({ variant = 'primary', size, block, busy, icon, className = '', children, disabled, ...rest }: BtnProps) {
  return (
    <button className={`btn ${variant} ${size ?? ''} ${block ? 'block' : ''} ${className}`} disabled={disabled || busy} {...rest}>
      {busy ? <span aria-hidden>…</span> : icon}{children}
    </button>
  );
}

// ---------- surfaces & layout ----------
export const Card = ({ children, flush, className = '' }: { children: ReactNode; flush?: boolean; className?: string }) =>
  <div className={`card ${flush ? 'flush' : ''} ${className}`}>{children}</div>;

export function Section({ title, meta, action, children }: { title: ReactNode; meta?: ReactNode; action?: ReactNode; children: ReactNode }) {
  return (
    <section className="col" style={{ gap: 10 }}>
      <div className="section-h"><h2>{title}</h2>{action ?? (meta && <span className="meta">{meta}</span>)}</div>
      {children}
    </section>
  );
}

/** Sticky frosted page header: back button, title, optional right side (property chip, actions). */
export function AppHeader({ title, back, right, children }: { title: ReactNode; back?: boolean; right?: ReactNode; children?: ReactNode }) {
  const nav = useNavigate();
  return (
    <header className="apphead">
      <div className="row1">
        {back && <button className="iconbtn" aria-label="Back" onClick={() => nav(-1)}>{Icon.back}</button>}
        <h1 className="grow ellipsis">{title}</h1>
        {right}
      </div>
      {children}
    </header>
  );
}

export const initials = (name?: string) =>
  (name ?? '?').trim().split(/\s+/).slice(0, 2).map((w) => w[0]?.toUpperCase() ?? '').join('') || '?';

export const Avatar = ({ name, size, src }: { name?: string; size?: 'sm' | 'lg'; src?: string }) =>
  <div className={`avatar ${size ?? ''}`} aria-hidden="true">{src ? <img src={src} alt="" /> : initials(name)}</div>;

// ---------- form controls ----------
/** Label tied to its control (useId) for accessibility. */
export function Field({ label, error, hint, children }: { label: ReactNode; error?: string; hint?: ReactNode; children: ReactNode }) {
  const autoId = useId();
  const isControl = isValidElement(children) && (children.type === Input || children.type === Select || children.type === TextArea || children.type === 'input');
  const id = isControl ? ((children.props as { id?: string }).id ?? autoId) : undefined;
  return (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      {isControl ? cloneElement(children as ReactElement<{ id?: string }>, { id }) : children}
      {hint && <span className="tiny muted">{hint}</span>}
      {error && <span className="err">{error}</span>}
    </div>
  );
}
export const Input = (p: ComponentProps<'input'>) => <input className="input" {...p} />;
export const Select = (p: ComponentProps<'select'>) => <select className="select" {...p} />;
export const TextArea = (p: ComponentProps<'textarea'>) => <textarea className="textarea" {...p} />;
export const Switch = ({ checked, onChange, label }: { checked: boolean; onChange: (v: boolean) => void; label: string }) =>
  <button type="button" role="switch" aria-checked={checked} aria-label={label} className="switch" onClick={() => onChange(!checked)} />;
export const Check = ({ label, checked, onChange }: { label: ReactNode; checked: boolean; onChange: (v: boolean) => void }) =>
  <label className="check"><input type="checkbox" checked={checked} onChange={(e) => onChange(e.target.checked)} />{label}</label>;

// ---------- display ----------
export type Tone = 'ok' | 'warn' | 'bad' | 'info' | 'gray' | 'gold';
export const Pill = ({ tone = 'gray', dot = true, children }: { tone?: Tone; dot?: boolean; children: ReactNode }) =>
  <span className={`pill ${tone} ${dot ? '' : 'nodot'}`}>{children}</span>;
export const Badge = Pill;
export const Spinner = () => <div className="spinner" role="status" aria-label="Loading" />;
export const Skeleton = ({ h = 120 }: { h?: number }) => <div className="skel" style={{ height: h }} />;
export function Empty({ children }: { children?: ReactNode }) { const t = useT(); return <div className="empty">{children ?? t('noData')}</div>; }
export function ErrorBox({ error, onRetry }: { error: unknown; onRetry?: () => void }) {
  const t = useT();
  return <div className="error col" style={{ gap: 8 }}><span>{errorMessage(error)}</span>{onRetry && <Button variant="secondary" size="sm" onClick={onRetry}>{t('retry')}</Button>}</div>;
}
export const Stat = ({ value, label }: { value: ReactNode; label: ReactNode }) =>
  <div className="col" style={{ gap: 2 }}><span className="num b" style={{ fontSize: 20 }}>{value}</span><span className="tiny muted">{label}</span></div>;

export function Seg<T extends string>({ value, options, onChange }: { value: T; options: { value: T; label: ReactNode }[]; onChange: (v: T) => void }) {
  return <div className="seg" role="tablist">{options.map((o) => <button key={o.value} role="tab" aria-selected={o.value === value} onClick={() => onChange(o.value)}>{o.label}</button>)}</div>;
}
export function Chips<T extends string>({ value, options, onChange }: { value: T; options: { value: T; label: ReactNode }[]; onChange: (v: T) => void }) {
  return <div className="chips" role="tablist">{options.map((o) => <button key={o.value} role="tab" aria-selected={o.value === value} className={`chip ${o.value === value ? 'on' : ''}`} onClick={() => onChange(o.value)}>{o.label}</button>)}</div>;
}

/** List row: optional leading icon/avatar, title, meta, trailing element, chevron when clickable. */
export function ListRow({ title, sub, lead, right, onClick, chevron }: { title: ReactNode; sub?: ReactNode; lead?: ReactNode; right?: ReactNode; onClick?: () => void; chevron?: boolean }) {
  const body = (
    <>
      {lead}
      <div className="grow"><div className="li-t ellipsis">{title}</div>{sub && <div className="li-m">{sub}</div>}</div>
      {right}
      {onClick && chevron !== false && <span className="chev">{Icon.chev}</span>}
    </>
  );
  return onClick ? <button className="li" onClick={onClick}>{body}</button> : <div className="li">{body}</div>;
}
export const LeadIcon = ({ icon, tone }: { icon: ReactNode; tone?: Tone }) => <div className={`li-ic ${tone ? 'tone-' + tone : ''}`}>{icon}</div>;

/** Query wrapper: skeleton, error with retry, or content. */
export function Async<T>({ q, children, skeleton = 120 }: { q: { data?: T; error: unknown; isLoading: boolean; refetch: () => unknown }; children: (d: T) => ReactNode; skeleton?: number }) {
  if (q.isLoading) return <Skeleton h={skeleton} />;
  if (q.error) return <ErrorBox error={q.error} onRetry={() => q.refetch()} />;
  if (q.data === undefined) return null;
  return <>{children(q.data)}</>;
}

// ---------- sheet ----------
export function Sheet({ title, onClose, children }: { title: ReactNode; onClose: () => void; children: ReactNode }) {
  useEffect(() => {
    const k = (e: KeyboardEvent) => e.key === 'Escape' && onClose();
    window.addEventListener('keydown', k);
    const prev = document.body.style.overflow; document.body.style.overflow = 'hidden';
    return () => { window.removeEventListener('keydown', k); document.body.style.overflow = prev; };
  }, [onClose]);
  return (
    <div className="scrim" onClick={onClose}>
      <div className="sheet" role="dialog" aria-modal="true" aria-label={typeof title === 'string' ? title : undefined} onClick={(e) => e.stopPropagation()}>
        <div className="handle" />
        <div className="row between"><h2>{title}</h2><button className="iconbtn" aria-label="Close" onClick={onClose}>{Icon.close}</button></div>
        {children}
      </div>
    </div>
  );
}

// ---------- toast ----------
const ToastCtx = createContext<(msg: string, bad?: boolean) => void>(() => {});
export function ToastProvider({ children }: { children: ReactNode }) {
  const [toast, setToast] = useState<{ msg: string; bad?: boolean } | null>(null);
  const timer = useRef<number>(undefined);
  const show = useCallback((msg: string, bad?: boolean) => {
    setToast({ msg, bad }); window.clearTimeout(timer.current);
    timer.current = window.setTimeout(() => setToast(null), 3200);
  }, []);
  return <ToastCtx.Provider value={show}>{children}{toast && <div className={`toast ${toast.bad ? 'bad' : ''}`} role="status">{toast.msg}</div>}</ToastCtx.Provider>;
}
export const useToast = () => useContext(ToastCtx);

export function errorMessage(e: unknown): string {
  if (e instanceof ApiError) {
    if (e.fields && Object.keys(e.fields).length) return Object.entries(e.fields).map(([k, v]) => `${k}: ${v}`).join(' · ');
    return e.message;
  }
  return e instanceof Error ? e.message : 'Something went wrong';
}

// ---------- authenticated documents & images ----------
export function DocViewer({ path }: { path: string }) {
  const t = useT();
  const [html, setHtml] = useState<string>();
  const [err, setErr] = useState<unknown>();
  const frame = useRef<HTMLIFrameElement>(null);
  useEffect(() => { setHtml(undefined); http.html(path).then(setHtml, setErr); }, [path]);
  if (err) return <ErrorBox error={err} />;
  if (html === undefined) return <Spinner />;
  return (
    <div className="col">
      <iframe ref={frame} className="doc-frame" title="document" sandbox="allow-same-origin allow-modals" srcDoc={html} />
      <Button variant="secondary" icon={Icon.download} onClick={() => frame.current?.contentWindow?.print()}>{t('print')}</Button>
    </div>
  );
}

export function AuthedImage({ path, alt }: { path: string; alt: string }) {
  const [src, setSrc] = useState<string>();
  useEffect(() => {
    let url: string | undefined;
    http.blob(path).then((b) => { url = URL.createObjectURL(b); setSrc(url); }, () => {});
    return () => { if (url) URL.revokeObjectURL(url); };
  }, [path]);
  return src ? <img src={src} alt={alt} style={{ width: '100%', borderRadius: 16 }} /> : <Spinner />;
}

/** Page header placed as the first child of `.page`: same sticky frosted bar, full width. */
export const PageHeader = ({ title, back, actions }: { title: ReactNode; back?: boolean; actions?: ReactNode }) =>
  <AppHeader title={title} back={back} right={actions || undefined} />;
