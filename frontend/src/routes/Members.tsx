import { useState } from 'react';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { listGroups } from '../api/claims';
import { listMembers } from '../api/members';
import NavHeader from './NavHeader';

const PAGE_SIZE = 25;

function formatCount(n: number) {
  return n > 100 ? '100+' : String(n);
}

export default function Members() {
  const groupsQuery = useQuery({ queryKey: ['groups'], queryFn: listGroups });
  const [groupId, setGroupId] = useState<number | ''>('');
  const [page, setPage] = useState(0);

  const membersQuery = useQuery({
    queryKey: ['members', groupId, page],
    queryFn: () => listMembers(groupId as number, page, PAGE_SIZE),
    enabled: typeof groupId === 'number',
    placeholderData: keepPreviousData,
  });

  const total = membersQuery.data?.totalElements ?? 0;
  const totalPages = membersQuery.data?.totalPages ?? 0;

  return (
    <div className="min-h-full bg-slate-50">
      <NavHeader />
      <main className="p-8 max-w-5xl mx-auto space-y-4">
        <h2 className="text-xl font-semibold text-slate-800">Members</h2>

        <div>
          <label className="block text-sm font-medium text-slate-700 mb-1">Group</label>
          <select
            value={groupId}
            onChange={(e) => {
              setGroupId(e.target.value ? Number(e.target.value) : '');
              setPage(0);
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

        {membersQuery.isFetching && !membersQuery.data && (
          <p className="text-sm text-slate-500">Loading…</p>
        )}

        {membersQuery.data && (
          <>
            <p className="text-sm text-slate-600">
              <span className="font-semibold text-slate-800">{formatCount(total)}</span>{' '}
              members in this group · sorted by newest first.
            </p>

            {total > 0 ? (
              <>
                <table className="w-full text-sm bg-white border rounded">
                  <thead className="bg-slate-50 text-left text-slate-600 uppercase text-xs">
                    <tr>
                      <th className="px-3 py-2">Member ID</th>
                      <th className="px-3 py-2">Name</th>
                      <th className="px-3 py-2">DOB</th>
                      <th className="px-3 py-2">Relationship</th>
                      <th className="px-3 py-2">Added</th>
                    </tr>
                  </thead>
                  <tbody>
                    {membersQuery.data.content.map((m) => (
                      <tr key={m.id} className="border-t">
                        <td className="px-3 py-2 font-mono">{m.externalId}</td>
                        <td className="px-3 py-2 text-slate-700">
                          {[m.firstName, m.lastName].filter(Boolean).join(' ') || '—'}
                        </td>
                        <td className="px-3 py-2 text-slate-600">{m.dateOfBirth ?? '—'}</td>
                        <td className="px-3 py-2 text-slate-600">{m.relationship ?? '—'}</td>
                        <td className="px-3 py-2 text-slate-500 text-xs">
                          {m.createdAt ? new Date(m.createdAt).toLocaleDateString() : '—'}
                        </td>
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
                      disabled={page === 0 || membersQuery.isFetching}
                      onClick={() => setPage((p) => Math.max(0, p - 1))}
                      className="px-3 py-1 border rounded disabled:opacity-40"
                    >
                      ← Prev
                    </button>
                    <button
                      disabled={page + 1 >= totalPages || membersQuery.isFetching}
                      onClick={() => setPage((p) => p + 1)}
                      className="px-3 py-1 border rounded disabled:opacity-40"
                    >
                      Next →
                    </button>
                  </div>
                </div>
              </>
            ) : (
              <p className="text-sm text-slate-500">No members in this group.</p>
            )}
          </>
        )}
      </main>
    </div>
  );
}
