import { useNavigate } from 'react-router-dom';
import { useAuth } from '../../context/AuthContext';
import { useTheme } from '../../context/ThemeContext';

export default function SettingsPage() {
  const navigate = useNavigate();
  const { user, logout } = useAuth();
  const { theme, toggleTheme } = useTheme();

  const handleLogout = () => {
    logout();
    navigate('/login', { replace: true });
  };

  return (
    <div className="space-y-6">
      <div>
        <h2 className="text-page text-ink-primary">Settings</h2>
        <p className="text-sm text-ink-muted">Manage appearance and account session.</p>
      </div>

      <section className="rounded-card border border-surface-border bg-surface p-5">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <h3 className="text-card text-ink-primary">Theme</h3>
            <p className="text-sm text-ink-muted">
              Current appearance: <span className="font-medium capitalize">{theme}</span>
            </p>
          </div>
          <button
            type="button"
            onClick={toggleTheme}
            className="rounded-control bg-accent px-4 py-2 text-sm font-medium text-white hover:bg-accent-hover"
          >
            Switch to {theme === 'dark' ? 'Light' : 'Dark'} Mode
          </button>
        </div>
      </section>

      <section className="rounded-card border border-surface-border bg-surface p-5">
        <h3 className="text-card text-ink-primary">Account</h3>
        {user ? (
          <div className="mt-2 space-y-1 text-sm text-ink-secondary">
            <p>
              Name: <span className="font-medium text-ink-primary">{user.displayName}</span>
            </p>
            <p>
              Email: <span className="font-mono text-ink-primary">{user.email}</span>
            </p>
          </div>
        ) : (
          <p className="mt-1 text-sm text-ink-muted">No active user profile loaded.</p>
        )}
        <div className="mt-4">
          <button
            type="button"
            onClick={handleLogout}
            className="rounded-control border border-surface-border px-4 py-2 text-sm font-medium text-ink-secondary hover:bg-surface-elevated hover:text-ink-primary"
          >
            Sign Out
          </button>
        </div>
      </section>
    </div>
  );
}
