import { Fragment, useState } from 'react';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { listClaimFiles, listGroups, listRowErrors } from '../api/claims';
import NavHeader from './NavHeader';

const PAGE_SIZE = 25;

export default function Files() {
  const groupsQuery = useQuery({ queryKey: ['groups'], queryFn: listGroups });
  const [groupId, setGroupId] = useState<number | ''>('');
  const [page, setPage] = useState(0);

  const filesQuery = useQuery({
    queryKey: ['claim-files', groupId, page],
    queryFn: () => listClaimFiles(groupId as number, page, PAGE_SIZE),
    enabled: typeof groupId === 'number',
    placeholderData: keepPreviousData,
  });

  const [openFileId, setOpenFileId] = useState<number | null>(null);
  const total = filesQuery.data?.totalElements ?? 0;
  const totalPages = filesQuery.data?.totalPages ?? 0;

  return (
    <div className="min-h-full bg-slate-50">
      <NavHeader />
      <main className="p-8 max-w-5xl mx-auto space-y-4">
        <h2 className="text-xl font-semibold text-slate-800">Claim files</h2>

        <div>
          <label className="block text-sm font-medium text-slate-700 mb-1">Group</label>
          <select
            value={groupId}
            onChange={(e) => {
              setGroupId(e.target.value ? Number(e.target.value) : '');
              setOpenFileId(null);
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

        {filesQuery.isFetching && !filesQuery.data && (
          <p className="text-sm text-slate-500">Loading…</p>
        )}
        {filesQuery.data && total === 0 && (
          <p className="text-sm text-slate-500">No files uploaded for this group yet.</p>
        )}

        {filesQuery.data && total > 0 && (
          <>
          <p className="text-sm text-slate-600">
            <span className="font-semibold text-slate-800">{total}</span> upload{total === 1 ? '' : 's'}.
          </p>
          <table className="w-full text-sm bg-white border rounded">
            <thead className="bg-slate-50 text-left text-slate-600 uppercase text-xs">
              <tr>
                <th className="px-3 py-2">Uploaded</th>
                <th className="px-3 py-2">Filename</th>
                <th className="px-3 py-2 text-right">Total</th>
                <th className="px-3 py-2 text-right">Loaded</th>
                <th className="px-3 py-2 text-right">Ignored</th>
                <th className="px-3 py-2 text-right">Errors</th>
              </tr>
            </thead>
            <tbody>
              {filesQuery.data.content.map((f) => (
                <Fragment key={f.id}>
                  <tr
                    onClick={() => setOpenFileId(openFileId === f.id ? null : f.id)}
                    className="border-t hover:bg-slate-50 cursor-pointer"
                  >
                    <td className="px-3 py-2 text-slate-600">
                      {new Date(f.uploadedAt).toLocaleString()}
                    </td>
                    <td className="px-3 py-2 font-mono">{f.filename}</td>
                    <td className="px-3 py-2 text-right">{f.rowCountTotal}</td>
                    <td className="px-3 py-2 text-right text-emerald-700">{f.rowCountLoaded}</td>
                    <td className="px-3 py-2 text-right">{f.rowCountIgnored}</td>
                    <td className={`px-3 py-2 text-right ${f.rowCountError ? 'text-red-700 font-semibold' : ''}`}>
                      {f.rowCountError}
                    </td>
                  </tr>
                  {openFileId === f.id && (
                    <tr className="border-t bg-slate-50">
                      <td colSpan={6} className="px-3 py-3">
                        <ErrorList fileId={f.id} />
                      </td>
                    </tr>
                  )}
                </Fragment>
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
                disabled={page === 0 || filesQuery.isFetching}
                onClick={() => setPage((p) => Math.max(0, p - 1))}
                className="px-3 py-1 border rounded disabled:opacity-40"
              >
                ← Prev
              </button>
              <button
                disabled={page + 1 >= totalPages || filesQuery.isFetching}
                onClick={() => setPage((p) => p + 1)}
                className="px-3 py-1 border rounded disabled:opacity-40"
              >
                Next →
              </button>
            </div>
          </div>
          </>
        )}
      </main>
    </div>
  );
}

function ErrorList({ fileId }: { fileId: number }) {
  const { data, isLoading } = useQuery({
    queryKey: ['file-errors', fileId],
    queryFn: () => listRowErrors(fileId),
  });
  if (isLoading) return <span className="text-xs text-slate-500">Loading errors…</span>;
  if (!data || data.length === 0)
    return <span className="text-xs text-slate-500">No errors for this file.</span>;
  return (
    <ul className="text-xs text-slate-700 space-y-1 font-mono max-h-64 overflow-auto">
      {data.map((e) => (
        <li key={e.rowNumber}>
          row {e.rowNumber}: {e.reason}
        </li>
      ))}
    </ul>
  );
}
