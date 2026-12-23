import { useAuth } from '../auth/AuthContext';

/**
 * Scaffold Dashboard. Real content (upload, alerts, member rank)
 * lands in the next phase once the backend endpoints exist.
 */
export default function Dashboard() {
  const { user, logout } = useAuth();

  return (
    <div className="min-h-full bg-slate-50">
      <header className="bg-white border-b px-6 py-4 flex items-center justify-between">
        <h1 className="text-lg font-semibold text-slate-800">Stop-Loss Claim Monitor</h1>
        <div className="flex items-center gap-4 text-sm">
          <span className="text-slate-600">
            {user?.email}
            <span className="text-slate-400 ml-1">({user?.role})</span>
          </span>
          <button
            onClick={logout}
            className="text-teal-700 hover:underline"
            type="button"
          >
            Sign out
          </button>
        </div>
      </header>
      <main className="p-8 space-y-4">
        <p className="text-slate-700">
          Dashboard scaffold. Alerts, uploads and the group member view land here as the
          backend endpoints go in.
        </p>
      </main>
    </div>
  );
}
