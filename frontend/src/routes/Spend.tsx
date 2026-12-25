import { useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { listGroups } from '../api/claims';
import { listPolicyYears, spendForGroup } from '../api/spend';
import NavHeader from './NavHeader';

function fmtMoney(cents: number) {
  return (cents / 100).toLocaleString('en-US', { style: 'currency', currency: 'USD' });
}

function barClass(pct: number) {
  if (pct >= 100) return 'bg-red-600';
  if (pct >= 75) return 'bg-amber-500';
  if (pct >= 50) return 'bg-blue-500';
  return 'bg-slate-400';
}

export default function Spend() {
  const groupsQuery = useQuery({ queryKey: ['groups'], queryFn: listGroups });
  const [groupId, setGroupId] = useState<number | ''>('');
  const [policyYearId, setPolicyYearId] = useState<number | ''>('');

  const yearsQuery = useQuery({
    queryKey: ['policy-years', groupId],
    queryFn: () => listPolicyYears(groupId as number),
    enabled: typeof groupId === 'number',
  });

  useEffect(() => {
    if (yearsQuery.data && yearsQuery.data.length > 0 && policyYearId === '') {
      setPolicyYearId(yearsQuery.data[0].id);
    }
  }, [yearsQuery.data, policyYearId]);

  const spendQuery = useQuery({
    queryKey: ['spend', groupId, policyYearId],
    queryFn: () => spendForGroup(groupId as number, policyYearId as number),
    enabled: typeof groupId === 'number' && typeof policyYearId === 'number',
  });

  return (
    <div className="min-h-full bg-slate-50">
      <NavHeader />
      <main className="p-8 max-w-6xl mx-auto space-y-4">
        <h2 className="text-xl font-semibold text-slate-800">Member spend</h2>

        <div className="flex gap-4 items-end">
          <div>
            <label className="block text-sm font-medium text-slate-700 mb-1">Group</label>
            <select
              value={groupId}
              onChange={(e) => {
                setGroupId(e.target.value ? Number(e.target.value) : '');
                setPolicyYearId('');
              }}
              className="border rounded px-3 py-2 text-sm"
              disabled={groupsQuery.isLoading}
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
            <label className="block text-sm font-medium text-slate-700 mb-1">Policy year</label>
            <select
              value={policyYearId}
              onChange={(e) => setPolicyYearId(e.target.value ? Number(e.target.value) : '')}
              className="border rounded px-3 py-2 text-sm"
              disabled={!yearsQuery.data || yearsQuery.data.length === 0}
            >
              <option value="">Select a year…</option>
              {yearsQuery.data?.map((py) => (
                <option key={py.id} value={py.id}>
                  {py.startDate} → {py.endDate} ({fmtMoney(py.deductibleCents)} deductible)
                </option>
              ))}
            </select>
          </div>
        </div>

        {spendQuery.isFetching && <p className="text-sm text-slate-500">Loading…</p>}

        {spendQuery.data && (
          <>
            <p className="text-sm text-slate-600">
              <span className="font-semibold text-slate-800">{spendQuery.data.rows.length}</span>{' '}
              of {spendQuery.data.memberCountTotal > 100 ? '100+' : spendQuery.data.memberCountTotal}{' '}
              members have claims in this year.
            </p>
            {spendQuery.data.rows.length === 0 ? (
              <p className="text-sm text-slate-500">No claim activity for this policy year.</p>
            ) : (
          <table className="w-full text-sm bg-white border rounded">
            <thead className="bg-slate-50 text-left text-slate-600 uppercase text-xs">
              <tr>
                <th className="px-3 py-2">Member</th>
                <th className="px-3 py-2">Name</th>
                <th className="px-3 py-2 text-right">Spend</th>
                <th className="px-3 py-2 text-right">Deductible</th>
                <th className="px-3 py-2 w-56">% Used</th>
                <th className="px-3 py-2 text-right">Excess</th>
              </tr>
            </thead>
            <tbody>
              {spendQuery.data.rows.map((r) => (
                <tr key={r.memberId} className="border-t">
                  <td className="px-3 py-2 font-mono">{r.memberExternalId}</td>
                  <td className="px-3 py-2 text-slate-700">{r.memberName ?? '—'}</td>
                  <td className="px-3 py-2 text-right">{fmtMoney(r.spendCents)}</td>
                  <td className="px-3 py-2 text-right">
                    {fmtMoney(r.deductibleCents)}
                    {r.laserApplied && (
                      <span className="ml-1 text-xs text-amber-700" title="Laser override">⚠</span>
                    )}
                  </td>
                  <td className="px-3 py-2">
                    <div className="flex items-center gap-2">
                      <div className="flex-1 h-2 bg-slate-100 rounded overflow-hidden">
                        <div
                          className={`h-full ${barClass(r.pctUsed)}`}
                          style={{ width: `${Math.min(r.pctUsed, 100)}%` }}
                        />
                      </div>
                      <span className="text-xs w-10 text-right text-slate-600">{r.pctUsed}%</span>
                    </div>
                  </td>
                  <td className={`px-3 py-2 text-right ${r.excessCents > 0 ? 'text-red-700 font-semibold' : 'text-slate-600'}`}>
                    {fmtMoney(r.excessCents)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
            )}
          </>
        )}
      </main>
    </div>
  );
}
