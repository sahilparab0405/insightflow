export default function StatCard({ label, value, helperText, loading = false }) {
  return (
    <div className="rounded-card border border-surface-border bg-surface p-5">
      <p className="text-caption uppercase tracking-wide text-ink-muted">{label}</p>
      {loading ? (
        <div className="mt-2 h-7 w-20 animate-pulse rounded bg-surface-elevated" />
      ) : (
        <p className="mt-2 text-2xl font-semibold text-ink-primary">{value ?? '—'}</p>
      )}
      {helperText && <p className="mt-1 text-xs text-ink-muted">{helperText}</p>}
    </div>
  );
}
