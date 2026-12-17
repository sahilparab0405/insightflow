import { useTheme } from '../context/ThemeContext';

export default function TopBar({ title, onOpenMenu }) {
  const { theme, toggleTheme } = useTheme();

  return (
    <header className="flex h-topbar items-center justify-between border-b border-surface-border bg-surface px-4 sm:px-6">
      <div className="flex items-center gap-3">
        <button
          type="button"
          onClick={onOpenMenu}
          aria-label="Open navigation menu"
          className="rounded-control border border-surface-border px-2.5 py-1.5 text-sm text-ink-secondary hover:bg-surface-elevated hover:text-ink-primary lg:hidden"
        >
          ☰
        </button>
        <h1 className="text-base font-semibold text-ink-primary sm:text-lg">{title}</h1>
      </div>

      <div className="flex items-center gap-3">
        <button
          type="button"
          onClick={toggleTheme}
          aria-label={`Switch to ${theme === 'dark' ? 'light' : 'dark'} theme`}
          className="rounded-control border border-surface-border bg-surface-elevated px-3 py-1.5 text-xs font-medium text-ink-secondary transition-colors hover:text-ink-primary"
        >
          {theme === 'dark' ? 'Light mode' : 'Dark mode'}
        </button>
      </div>
    </header>
  );
}
