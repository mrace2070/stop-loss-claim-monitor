import { useState } from 'react';
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { acknowledgeAlert, listAlerts } from '../api/alerts';
import type { AlertStatus, AlertView } from '../api/alerts';
import { listGroups } from '../api/claims';
import { useAuth } from '../auth/AuthContext';
import NavHeader from './NavHeader';

const PAGE_SIZE = 25;

function fmtMoney(cents: number) {
  return (cents / 100).toLocaleString('en-US', { style: 'currency', currency: 'USD' });
}

export default function Alerts() {
  const { user } = useAuth();
  const isAnalyst = user?.role === 'ANALYST';
  const groupsQuery = useQuery({ queryKey: ['groups'], queryFn: listGroups });
  // Analysts watch every group, so their queue opens on all of them.
  const [groupId, setGroupId] = useState<number | 'all' | ''>(isAnalyst ? 'all' : '');
  const [status, setStatus] = useState<AlertStatus | ''>('OPEN');
  const [page, setPage] = useState(0);
  const [acking, setAcking] = useState<AlertView | null>(null);

  const alertsQuery = useQuery({
    queryKey: ['alerts', groupId, status, page],
    queryFn: () => listAlerts(groupId as number | 'all', status || undefined, page, PAGE_SIZE),
    enabled: groupId !== '',
    placeholderData: keepPreviousData,
  });

  const total = alertsQuery.data?.totalElements ?? 0;
  const totalPages = alertsQuery.data?.totalPages ?? 0;

  return (
    <div className="min-h-full bg-slate-50">
      <NavHeader />
      <main className="p-8 max-w-6xl mx-auto space-y-4">
        <h2 className="text-xl font-semibold text-slate-800">Alerts</h2>

        <div className="flex gap-4 items-end">
          <div>
            <label className="block text-sm font-medium text-slate-700 mb-1">Group</label>
            <select
              value={groupId}
              onChange={(e) => {
                const v = e.target.value;
                setGroupId(v === 'all' ? 'all' : v ? Number(v) : '');
                setPage(0);
              }}
              className="border rounded px-3 py-2 text-sm"
              disabled={groupsQuery.isLoading}
            >
              {isAnalyst ? (
                <option value="all">All groups</option>
              ) : (
                <option value="">Select a group…</option>
              )}
              {groupsQuery.data?.map((g) => (
                <option key={g.id} value={g.id}>
                  {g.externalId} — {g.name}
                </option>
              ))}
            </select>
          </div>
          <div>
            <label className="block text-sm font-medium text-slate-700 mb-1">Status</label>
            <select
              value={status}
              onChange={(e) => {
                setStatus(e.target.value as AlertStatus | '');
                setPage(0);
              }}
              className="border rounded px-3 py-2 text-sm"
            >
              <option value="">All</option>
              <option value="OPEN">Open</option>
              <option value="ACKNOWLEDGED">Acknowledged</option>
            </select>
          </div>
        </div>

        {alertsQuery.isFetching && !alertsQuery.data && (
          <p className="text-sm text-slate-500">Loading…</p>
        )}
        {alertsQuery.data && total === 0 && (
          <p className="text-sm text-slate-500">No alerts match.</p>
        )}

        {alertsQuery.data && total > 0 && (
          <>
          <p className="text-sm text-slate-600">
            <span className="font-semibold text-slate-800">{total}</span> alert{total === 1 ? '' : 's'}.
          </p>
          <table className="w-full text-sm bg-white border rounded">
            <thead className="bg-slate-50 text-left text-slate-600 uppercase text-xs">
              <tr>
                <th className="px-3 py-2">Fired</th>
                <th className="px-3 py-2">Member</th>
                <th className="px-3 py-2">Policy year</th>
                <th className="px-3 py-2 text-right">Threshold</th>
                <th className="px-3 py-2 text-right">Spend / Deductible</th>
                <th className="px-3 py-2">Status</th>
                <th className="px-3 py-2">Note</th>
                {isAnalyst && <th className="px-3 py-2"></th>}
              </tr>
            </thead>
            <tbody>
              {alertsQuery.data.content.map((a) => (
                <tr key={a.id} className="border-t">
                  <td className="px-3 py-2 text-slate-600">
                    {new Date(a.firedAt).toLocaleString()}
                  </td>
                  <td className="px-3 py-2">
                    {groupId === 'all' && (
                      <span className="text-slate-500">
                        {groupsQuery.data?.find((g) => g.id === a.groupId)?.externalId ?? a.groupId} ·{' '}
                      </span>
                    )}
                    <span className="font-mono">{a.memberExternalId}</span>
                    {a.memberName && <span className="text-slate-500"> — {a.memberName}</span>}
                  </td>
                  <td className="px-3 py-2 text-slate-600">
                    {a.policyYearStart} → {a.policyYearEnd}
                  </td>
                  <td className="px-3 py-2 text-right font-semibold">{a.threshold}%</td>
                  <td className="px-3 py-2 text-right">
                    {fmtMoney(a.spendCentsAtFire)} / {fmtMoney(a.deductibleCentsAtFire)}
                  </td>
                  <td className="px-3 py-2">
                    <StatusBadge status={a.status} />
                  </td>
                  <td className="px-3 py-2 text-xs text-slate-600 max-w-xs">
                    {a.note ?? ''}
                  </td>
                  {isAnalyst && (
                    <td className="px-3 py-2 text-right">
                      {a.status === 'OPEN' && (
                        <button
                          onClick={() => setAcking(a)}
                          className="text-teal-700 hover:underline text-sm"
                        >
                          Acknowledge
                        </button>
                      )}
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
          <div className="flex items-center justify-between text-sm text-slate-600">
            <span>
              Page {page + 1} of {totalPages} · showing{' '}
              {Math.min(page * PAGE_SIZE + 1, total)}–
              {Math.min((page + 1) * PAGE_SIZE, total)} of {total}
            </span>
            <div className="flex gap-2">
              <button
                disabled={page === 0 || alertsQuery.isFetching}
                onClick={() => setPage((p) => Math.max(0, p - 1))}
                className="px-3 py-1 border rounded disabled:opacity-40"
              >
                ← Prev
              </button>
              <button
                disabled={page + 1 >= totalPages || alertsQuery.isFetching}
                onClick={() => setPage((p) => p + 1)}
                className="px-3 py-1 border rounded disabled:opacity-40"
              >
                Next →
              </button>
            </div>
          </div>
          </>
        )}

        {acking && <AckModal alert={acking} onClose={() => setAcking(null)} />}
      </main>
    </div>
  );
}

function StatusBadge({ status }: { status: AlertStatus }) {
  const cls =
    status === 'OPEN'
      ? 'bg-red-50 text-red-700 border-red-200'
      : 'bg-slate-50 text-slate-700 border-slate-200';
  return (
    <span className={`inline-block px-2 py-0.5 text-xs border rounded ${cls}`}>{status}</span>
  );
}

function AckModal({ alert, onClose }: { alert: AlertView; onClose: () => void }) {
  const qc = useQueryClient();
  const [note, setNote] = useState('');
  const mutation = useMutation({
    mutationFn: () => acknowledgeAlert(alert.id, note.trim()),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['alerts'] });
      onClose();
    },
  });
  const error =
    mutation.error && typeof mutation.error === 'object' && 'response' in mutation.error
      ? (mutation.error as { response?: { data?: { detail?: string } } }).response?.data?.detail ??
        (mutation.error as Error).message
      : (mutation.error as Error | undefined)?.message;

  return (
    <div className="fixed inset-0 bg-black/40 flex items-center justify-center p-6 z-50">
      <div className="bg-white rounded shadow max-w-lg w-full p-6 space-y-4">
        <h3 className="text-lg font-semibold text-slate-800">
          Acknowledge {alert.threshold}% alert
        </h3>
        <p className="text-sm text-slate-600">
          Member <span className="font-mono">{alert.memberExternalId}</span>, fired{' '}
          {new Date(alert.firedAt).toLocaleString()}.
        </p>
        <label className="block text-sm font-medium text-slate-700">
          Note (required)
          <textarea
            value={note}
            onChange={(e) => setNote(e.target.value)}
            rows={4}
            required
            className="mt-1 w-full border rounded px-3 py-2 text-sm"
            placeholder="Reviewed with broker; follow-up on reversal expected"
          />
        </label>
        {error && (
          <p className="text-sm text-red-700 bg-red-50 border border-red-200 rounded p-2">
            {error}
          </p>
        )}
        <div className="flex justify-end gap-2">
          <button
            type="button"
            onClick={onClose}
            className="px-3 py-2 text-sm text-slate-700 hover:bg-slate-100 rounded"
          >
            Cancel
          </button>
          <button
            type="button"
            disabled={mutation.isPending || !note.trim()}
            onClick={() => mutation.mutate()}
            className="bg-teal-700 text-white px-4 py-2 rounded text-sm disabled:bg-slate-300"
          >
            {mutation.isPending ? 'Saving…' : 'Acknowledge'}
          </button>
        </div>
      </div>
    </div>
  );
}
