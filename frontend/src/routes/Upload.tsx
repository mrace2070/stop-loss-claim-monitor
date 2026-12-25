import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { listGroups, uploadClaimFile } from '../api/claims';
import type { IngestResult } from '../api/claims';
import NavHeader from './NavHeader';

export default function Upload() {
  const qc = useQueryClient();
  const groupsQuery = useQuery({ queryKey: ['groups'], queryFn: listGroups });
  const [groupId, setGroupId] = useState<number | ''>('');
  const [file, setFile] = useState<File | null>(null);
  const [result, setResult] = useState<IngestResult | null>(null);

  const mutation = useMutation({
    mutationFn: ({ gid, f }: { gid: number; f: File }) => uploadClaimFile(gid, f),
    onSuccess: (data) => {
      setResult(data);
      qc.invalidateQueries({ queryKey: ['claim-files'] });
      qc.invalidateQueries({ queryKey: ['alerts'] });
      qc.invalidateQueries({ queryKey: ['spend'] });
    },
  });

  function onSubmit(e: React.FormEvent) {
    e.preventDefault();
    if (typeof groupId !== 'number' || !file) return;
    setResult(null);
    mutation.mutate({ gid: groupId, f: file });
  }

  const error =
    mutation.error && typeof mutation.error === 'object' && 'response' in mutation.error
      ? (mutation.error as { response?: { data?: { detail?: string } } }).response?.data?.detail ??
        (mutation.error as Error).message
      : (mutation.error as Error | undefined)?.message;

  return (
    <div className="min-h-full bg-slate-50">
      <NavHeader />
      <main className="p-8 max-w-3xl mx-auto space-y-6">
        <h2 className="text-xl font-semibold text-slate-800">Upload claims file</h2>

        <form onSubmit={onSubmit} className="space-y-4 bg-white border rounded p-6">
          <div>
            <label className="block text-sm font-medium text-slate-700 mb-1">Group</label>
            <select
              value={groupId}
              onChange={(e) => setGroupId(e.target.value ? Number(e.target.value) : '')}
              className="w-full border rounded px-3 py-2 text-sm"
              disabled={groupsQuery.isLoading}
              required
            >
              <option value="">Select a group…</option>
              {groupsQuery.data?.map((g) => (
                <option key={g.id} value={g.id}>
                  {g.externalId} — {g.name}
                </option>
              ))}
            </select>
          </div>

          <div>
            <label className="block text-sm font-medium text-slate-700 mb-1">CSV file</label>
            <input
              type="file"
              accept=".csv,text/csv"
              onChange={(e) => setFile(e.target.files?.[0] ?? null)}
              className="text-sm"
              required
            />
          </div>

          <button
            type="submit"
            disabled={mutation.isPending || !file || groupId === ''}
            className="bg-teal-700 text-white px-4 py-2 rounded disabled:bg-slate-300"
          >
            {mutation.isPending ? 'Uploading…' : 'Upload'}
          </button>

          {error && (
            <p className="text-sm text-red-700 bg-red-50 border border-red-200 rounded p-2">
              {error}
            </p>
          )}
        </form>

        {result && <ResultPanel result={result} />}
      </main>
    </div>
  );
}

function ResultPanel({ result }: { result: IngestResult }) {
  return (
    <section className="bg-white border rounded p-6 space-y-3">
      <div className="flex items-center justify-between">
        <h3 className="text-lg font-semibold text-slate-800">
          {result.duplicateOfPriorUpload ? 'Already uploaded (no-op)' : 'Uploaded'}
          : <span className="font-mono text-sm">{result.filename}</span>
        </h3>
        <span className="text-xs text-slate-500">file id {result.fileId}</span>
      </div>
      <dl className="grid grid-cols-4 gap-4 text-sm">
        <Stat label="Total rows" value={result.rowCountTotal} />
        <Stat label="Loaded" value={result.rowCountLoaded} tone="good" />
        <Stat label="Ignored" value={result.rowCountIgnored} />
        <Stat label="Errors" value={result.rowCountError} tone={result.rowCountError ? 'bad' : undefined} />
      </dl>
      {result.errors.length > 0 && (
        <div>
          <h4 className="text-sm font-semibold text-slate-700 mt-4 mb-2">
            First {result.errors.length} errors
          </h4>
          <ul className="text-xs text-slate-700 space-y-1 font-mono">
            {result.errors.slice(0, 10).map((e) => (
              <li key={e.rowNumber}>
                row {e.rowNumber}: {e.reason}
              </li>
            ))}
          </ul>
        </div>
      )}
      <FiredAlerts result={result} />
    </section>
  );
}

function FiredAlerts({ result }: { result: IngestResult }) {
  if (result.duplicateOfPriorUpload) return null;
  if (result.firedAlerts.length === 0) {
    return <p className="text-sm text-slate-500 border-t pt-3">No new alerts fired.</p>;
  }
  return (
    <div className="border-t pt-3">
      <h4 className="text-sm font-semibold text-slate-700 mb-2">
        {result.firedAlerts.length} alert{result.firedAlerts.length === 1 ? '' : 's'} fired
      </h4>
      <ul className="text-sm space-y-1">
        {result.firedAlerts.map((a) => (
          <li key={a.alertId} className="flex gap-3">
            <span className="text-red-700 font-semibold">{a.threshold}%</span>
            <span className="font-mono">{a.memberExternalId}</span>
            <span className="text-slate-600">
              ${(a.spendCents / 100).toLocaleString()} of ${(a.deductibleCents / 100).toLocaleString()}
            </span>
          </li>
        ))}
      </ul>
    </div>
  );
}

function Stat({ label, value, tone }: { label: string; value: number; tone?: 'good' | 'bad' }) {
  const toneClass =
    tone === 'good' ? 'text-emerald-700' : tone === 'bad' ? 'text-red-700' : 'text-slate-800';
  return (
    <div>
      <div className="text-xs uppercase tracking-wide text-slate-500">{label}</div>
      <div className={`text-2xl font-semibold ${toneClass}`}>{value}</div>
    </div>
  );
}
