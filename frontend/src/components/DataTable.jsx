import EmptyState from './EmptyState';
import ErrorBanner from './ErrorBanner';
import LoadingSkeleton from './LoadingSkeleton';

export default function DataTable({
  columns = [],
  rows = [],
  loading = false,
  error = null,
  onRetry,
  emptyTitle = 'No records yet',
  emptyDescription = 'Data will appear here once available.',
  page = 0,
  totalPages = 0,
  onPageChange,
}) {
  if (loading) {
    return <LoadingSkeleton rows={4} label="Loading table data..." />;
  }

  if (error) {
    return <ErrorBanner message={error} onRetry={onRetry} />;
  }

  if (!rows || rows.length === 0) {
    return <EmptyState title={emptyTitle} description={emptyDescription} />;
  }

  return (
    <div className="overflow-hidden rounded-card border border-surface-border bg-surface">
      <div className="overflow-x-auto">
        <table className="min-w-full divide-y divide-surface-border text-left text-sm">
          <thead className="bg-surface-elevated">
            <tr>
              {columns.map((col) => (
                <th
                  key={col.key}
                  scope="col"
                  className="whitespace-nowrap px-4 py-3 text-caption uppercase tracking-wide text-ink-muted"
                >
                  {col.label}
                </th>
              ))}
            </tr>
          </thead>
          <tbody className="divide-y divide-surface-border">
            {rows.map((row, rowIndex) => (
              <tr key={row.id ?? rowIndex} className="hover:bg-surface-elevated/50">
                {columns.map((col) => (
                  <td key={col.key} className="whitespace-nowrap px-4 py-3 text-ink-secondary">
                    {col.render ? col.render(row) : (row[col.key] ?? '—')}
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {totalPages > 1 && onPageChange && (
        <div className="flex items-center justify-between border-t border-surface-border px-4 py-3 text-xs text-ink-muted">
          <span>
            Page {page + 1} of {totalPages}
          </span>
          <div className="flex gap-2">
            <button
              type="button"
              disabled={page <= 0}
              onClick={() => onPageChange(page - 1)}
              className="rounded-control border border-surface-border px-3 py-1 text-ink-secondary hover:bg-surface-elevated disabled:opacity-40"
            >
              Previous
            </button>
            <button
              type="button"
              disabled={page + 1 >= totalPages}
              onClick={() => onPageChange(page + 1)}
              className="rounded-control border border-surface-border px-3 py-1 text-ink-secondary hover:bg-surface-elevated disabled:opacity-40"
            >
              Next
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
