import { Routes, Route, Navigate } from 'react-router-dom';
import Login from './routes/Login';
import Dashboard from './routes/Dashboard';
import Upload from './routes/Upload';
import Files from './routes/Files';
import Spend from './routes/Spend';
import Alerts from './routes/Alerts';
import Members from './routes/Members';
import { useAuth } from './auth/AuthContext';
import type { JSX } from 'react';

function Protected({ children }: { children: JSX.Element }) {
  const { user } = useAuth();
  if (!user) return <Navigate to="/login" replace />;
  return children;
}

function AnalystOnly({ children }: { children: JSX.Element }) {
  const { user } = useAuth();
  if (!user) return <Navigate to="/login" replace />;
  if (user.role !== 'ANALYST') return <Navigate to="/" replace />;
  return children;
}

export default function App() {
  return (
    <Routes>
      <Route path="/login" element={<Login />} />
      <Route
        path="/"
        element={
          <Protected>
            <Dashboard />
          </Protected>
        }
      />
      <Route
        path="/files"
        element={
          <Protected>
            <Files />
          </Protected>
        }
      />
      <Route
        path="/upload"
        element={
          <AnalystOnly>
            <Upload />
          </AnalystOnly>
        }
      />
      <Route
        path="/spend"
        element={
          <Protected>
            <Spend />
          </Protected>
        }
      />
      <Route
        path="/alerts"
        element={
          <Protected>
            <Alerts />
          </Protected>
        }
      />
      <Route
        path="/members"
        element={
          <Protected>
            <Members />
          </Protected>
        }
      />
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}
