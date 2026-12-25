import { Link } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import NavHeader from './NavHeader';

/**
 * Dashboard landing. The real content (alerts, member rank) arrives with
 * Phase 4. For now, point the user at the uploads page they need.
 */
export default function Dashboard() {
  const { user } = useAuth();
  const isAnalyst = user?.role === 'ANALYST';

  return (
    <div className="min-h-full bg-slate-50">
      <NavHeader />
      <main className="p-8 max-w-3xl mx-auto space-y-4">
        <h2 className="text-xl font-semibold text-slate-800">
          Welcome, {user?.email}
        </h2>
        <p className="text-slate-700">
          Alerts, spend rankings and member drill-downs land here as the alert phase
          goes in. For now:
        </p>
        <ul className="list-disc list-inside text-slate-700 space-y-1">
          {isAnalyst && (
            <li>
              <Link to="/upload" className="text-teal-700 hover:underline">
                Upload a claims file
              </Link>
            </li>
          )}
          <li>
            <Link to="/files" className="text-teal-700 hover:underline">
              Browse uploaded files and their errors
            </Link>
          </li>
        </ul>
      </main>
    </div>
  );
}
