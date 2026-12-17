export default function LoadingSkeleton({ rows = 3, label = 'Loading content...' }) {
  return (
    <div role="status" aria-label={label} className="space-y-3 rounded-card border border-surface-border bg-surface p-5">
      <span className="sr-only">{label}</span>
      {Array.from({ length: rows }).map((_, index) => (
        <div
          key={index}
          className="h-4 animate-pulse rounded bg-surface-elevated"
          style={{ width: `${Math.max(45, 100 - index * 15)}%` }}
        />
      ))}
    </div>
  );
}
