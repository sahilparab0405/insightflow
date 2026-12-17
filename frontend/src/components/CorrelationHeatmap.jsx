import EmptyState from './EmptyState';
import ErrorBanner from './ErrorBanner';
import LoadingSkeleton from './LoadingSkeleton';

function cellColorClass(value) {
  if (value == null || Number.isNaN(value)) return 'bg-surface-elevated text-ink-muted';
  const abs = Math.abs(value);
  if (abs >= 0.7) {
    return value > 0
      ? 'bg-blue-600/35 text-ink-primary'
      : 'bg-rose-600/35 text-ink-primary';
  }
  if (abs >= 0.4) {
    return value > 0
      ? 'bg-blue-500/20 text-ink-secondary'
      : 'bg-rose-500/20 text-ink-secondary';
  }
  return 'bg-surface-elevated/60 text-ink-muted';
}

export default function CorrelationHeatmap({ columns = [], matrix = [], loading = false, error = null }) {
  if (loading) return <LoadingSkeleton rows={4} label="Loading correlation matrix..." />;
  if (error) return <ErrorBanner message={error} />;

  if (!columns || columns.length < 2 || !matrix || matrix.length === 0) {
    return (
      <EmptyState
        title="No correlation matrix yet"
        description="At least two numeric columns are required to compute Pearson or Spearman correlations."
      />
    );
  }

  return (
    <div className="overflow-x-auto rounded-card border border-surface-border bg-surface p-4">
      <table className="min-w-full border-separate border-spacing-1 text-center text-xs">
        <thead>
          <tr>
            <th className="px-2 py-1 text-left text-ink-muted">Column</th>
            {columns.map((col) => (
              <th key={col} className="px-2 py-1 font-medium text-ink-secondary">
                {col}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {columns.map((rowCol, rIdx) => (
            <tr key={rowCol}>
              <th scope="row" className="px-2 py-1 text-left font-medium text-ink-secondary">
                {rowCol}
              </th>
              {columns.map((col, cIdx) => {
                const val = matrix[rIdx]?.[cIdx];
                return (
                  <td
                    key={col}
                    className={`rounded px-2 py-1.5 font-mono ${cellColorClass(val)}`}
                  >
                    {typeof val === 'number' ? val.toFixed(2) : '—'}
                  </td>
                );
              })}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
