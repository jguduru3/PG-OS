import { useEffect, useState } from 'react';
import type { ImportResult } from '@/core/api/types';
import { downloadBlob } from '@/core/format';
import { useT } from '@/core/i18n';
import { Button, Card, ErrorBox, Field, Input, PageHeader, Select } from '@/shared/ui/components';
import { useScope } from '@/features/common/api';
import { tenantsApi, useTenantMutation } from './api';

/** Excel import: check first (nothing is added), then import only when every row is valid. */
export function ImportPage() {
  const t = useT();
  const { one, properties } = useScope();
  const [pid, setPid] = useState<number | null>(one);
  useEffect(() => { if (pid === null && one !== null) setPid(one); }, [one, pid]);
  const [file, setFile] = useState<File>();
  const [res, setRes] = useState<ImportResult>();
  const run = useTenantMutation((commit: boolean) => tenantsApi.importSheet(pid!, file!, commit));
  const go = (commit: boolean) => run.mutate(commit, { onSuccess: setRes });
  return (
    <div className="page">
      <PageHeader back title={t('importExcel')} />
      <Card>
        <div className="col">
          <Button variant="ghost" onClick={async () => downloadBlob(await tenantsApi.template(), 'tenant-import-template.xlsx')}>{t('template')}</Button>
          <Field label={t('properties')}>
            <Select value={pid ?? ''} onChange={(e) => setPid(Number(e.target.value))}>{properties.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}</Select>
          </Field>
          <Input type="file" accept=".xlsx" onChange={(e) => { setFile(e.target.files?.[0]); setRes(undefined); }} />
          <Button variant="secondary" disabled={!file || !pid} busy={run.isPending} onClick={() => go(false)}>{t('checkFile')}</Button>
          {run.error && <ErrorBox error={run.error} />}
        </div>
      </Card>
      {res && (
        <Card>
          {res.committed ? <p><b>{res.added}</b> {t('imported')}</p> : res.errors.length ? (
            <div className="col">
              <p className="error" style={{ margin: 0 }}>{t('rowProblems')}</p>
              <div className="list">
                {res.errors.map((e, i) => <div key={i} className="small" style={{ padding: '6px 0' }}>#{e.row} · <b>{e.column}</b>: {e.problem}</div>)}
              </div>
            </div>
          ) : (
            <div className="col">
              <p><b>{res.valid}</b> {t('rowsOk')}</p>
              <Button busy={run.isPending} onClick={() => go(true)}>{t('importNow')}</Button>
            </div>
          )}
        </Card>
      )}
    </div>
  );
}
