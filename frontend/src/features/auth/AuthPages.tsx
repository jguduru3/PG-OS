import { useEffect, useState, type FormEvent } from 'react';
import { Link, Navigate, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { Button, ErrorBox, Field, Input, Select, Sheet, Spinner } from '@/shared/ui/components';
import { LANGS, i18n, useT } from '@/core/i18n';
import type { Lang } from '@/core/api/types';
import { isStaff, useSession } from '@/core/auth/session';
import { authApi } from './api';

function Brand() {
  const t = useT();
  return (
    <div className="col" style={{ gap: 10 }}>
      <div className="avatar brandmark">PG</div>
      <h1 style={{ fontSize: 28 }}>{t('appName')}</h1>
      <p className="muted">{t('loginTitle')}</p>
    </div>
  );
}

function LangPicker() {
  const t = useT();
  return (
    <Field label={t('language')}>
      <Select value={t.lang} onChange={(e) => i18n.set(e.target.value as Lang)}>
        {LANGS.map((l) => <option key={l.code} value={l.code}>{l.label}</option>)}
      </Select>
    </Field>
  );
}

const pinProps = { type: 'password', inputMode: 'numeric' as const, autoComplete: 'current-password', maxLength: 6, pattern: '\\d{4,6}' };

export function LoginPage() {
  const t = useT();
  const s = useSession();
  const nav = useNavigate();
  const [mobile, setMobile] = useState('');
  const [pin, setPin] = useState('');
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<unknown>();
  const [tenantHelp, setTenantHelp] = useState(false);
  if (isStaff(s)) return <Navigate to="/" replace />;
  if (s?.role === 'TENANT') return <Navigate to="/me" replace />;
  const submit = async (e: FormEvent) => {
    e.preventDefault(); setBusy(true); setErr(undefined);
    try { await authApi.login(mobile, pin); nav('/', { replace: true }); } catch (x) { setErr(x); } finally { setBusy(false); }
  };
  return (
    <form className="auth" onSubmit={submit}>
      <Brand />
      <div className="glass panel">
        <Field label={t('mobile')}><Input inputMode="tel" autoComplete="tel" placeholder="+91 98XXX XXXXX" value={mobile} onChange={(e) => setMobile(e.target.value)} required /></Field>
        <Field label={t('pin')}><Input {...pinProps} value={pin} onChange={(e) => setPin(e.target.value)} required /></Field>
        {err !== undefined && <ErrorBox error={err} />}
        <Button block busy={busy}>{t('login')}</Button>
      </div>
      <Link to="/register" className="small b" style={{ textAlign: 'center' }}>{t('newHere')}</Link>
      <Button type="button" variant="secondary" block onClick={() => setTenantHelp(true)}>{t('iAmTenant')}</Button>
      <LangPicker />
      {tenantHelp && <Sheet title={t('iAmTenant')} onClose={() => setTenantHelp(false)}><p>{t('tenantLoginHelp')}</p></Sheet>}
    </form>
  );
}

export function RegisterPage() {
  const t = useT();
  const nav = useNavigate();
  const [f, setF] = useState({ pgName: '', ownerName: '', mobile: '', pin: '' });
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<unknown>();
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value });
  const submit = async (e: FormEvent) => {
    e.preventDefault(); setBusy(true); setErr(undefined);
    try { await authApi.register({ ...f, language: t.lang }); nav('/settings', { replace: true }); } catch (x) { setErr(x); } finally { setBusy(false); }
  };
  return (
    <form className="auth" onSubmit={submit}>
      <Brand />
      <LangPicker />
      <div className="glass panel">
      <Field label={t('pgName')}><Input value={f.pgName} onChange={set('pgName')} required maxLength={120} /></Field>
      <Field label={t('ownerName')}><Input value={f.ownerName} onChange={set('ownerName')} required maxLength={120} /></Field>
      <Field label={t('mobile')}><Input inputMode="tel" value={f.mobile} onChange={set('mobile')} required /></Field>
      <Field label={t('choosePin')}><Input {...pinProps} autoComplete="new-password" value={f.pin} onChange={set('pin')} required /></Field>
      {err !== undefined && <ErrorBox error={err} />}
      <Button block busy={busy}>{t('register')}</Button>
      </div>
      <Link to="/login" className="small">{t('haveAccount')}</Link>
    </form>
  );
}

/** Staff invite link: /join?token=... */
export function JoinPage() {
  const t = useT();
  const nav = useNavigate();
  const [params] = useSearchParams();
  const [pin, setPin] = useState('');
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<unknown>();
  const token = params.get('token') ?? '';
  const submit = async (e: FormEvent) => {
    e.preventDefault(); setBusy(true); setErr(undefined);
    try { await authApi.acceptInvite(token, pin); nav('/', { replace: true }); } catch (x) { setErr(x); } finally { setBusy(false); }
  };
  return (
    <form className="auth" onSubmit={submit}>
      <Brand />
      <h2>{t('joinTitle')}</h2>
      <Field label={t('choosePin')}><Input {...pinProps} autoComplete="new-password" value={pin} onChange={(e) => setPin(e.target.value)} required /></Field>
      {err !== undefined && <ErrorBox error={err} />}
      <Button block busy={busy} disabled={!token}>{t('setPin')}</Button>
      <LangPicker />
    </form>
  );
}

/** Tenant magic link from WhatsApp: /t/:token -> tenant app. */
export function MagicLinkPage() {
  const t = useT();
  const { token = '' } = useParams();
  const nav = useNavigate();
  const [err, setErr] = useState<unknown>();
  useEffect(() => {
    authApi.tenant(token).then(() => nav('/me', { replace: true }), setErr);
  }, [token, nav]);
  return (
    <div className="auth">
      <Brand />
      {err ? <ErrorBox error={new Error(t('linkInvalid'))} /> : <><Spinner /><p className="muted">{t('openingApp')}</p></>}
    </div>
  );
}
