import { Link, NavLink } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';

export default function NavHeader() {
  const { user, logout } = useAuth();
  const isAnalyst = user?.role === 'ANALYST';

  const navLink = ({ isActive }: { isActive: boolean }) =>
    [
      'text-sm px-2 py-1 rounded',
      isActive ? 'bg-slate-100 text-slate-900' : 'text-slate-600 hover:text-slate-900',
    ].join(' ');

  return (
    <header className="bg-white border-b px-6 py-3 flex items-center justify-between">
      <div className="flex items-center gap-6">
        <Link to="/" className="text-lg font-semibold text-slate-800">
          Stop-Loss Claim Monitor
        </Link>
        <nav className="flex items-center gap-1">
          <NavLink to="/" end className={navLink}>Dashboard</NavLink>
          <NavLink to="/files" className={navLink}>Files</NavLink>
          <NavLink to="/members" className={navLink}>Members</NavLink>
          <NavLink to="/spend" className={navLink}>Spend</NavLink>
          <NavLink to="/alerts" className={navLink}>Alerts</NavLink>
          {isAnalyst && <NavLink to="/upload" className={navLink}>Upload</NavLink>}
        </nav>
      </div>
      <div className="flex items-center gap-4 text-sm">
        <span className="text-slate-600">
          {user?.email}
          <span className="text-slate-400 ml-1">({user?.role})</span>
        </span>
        <button onClick={logout} className="text-teal-700 hover:underline" type="button">
          Sign out
        </button>
      </div>
    </header>
  );
}
