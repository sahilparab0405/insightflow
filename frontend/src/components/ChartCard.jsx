import { useRef } from 'react';
import { exportChartContainerAsPng } from '../utils/chartExport';
import EmptyState from './EmptyState';
import ErrorBanner from './ErrorBanner';
import LoadingSkeleton from './LoadingSkeleton';

export default function ChartCard({
  title,
  subtitle,
  loading = false,
  error = null,
  onRetry,
  isEmpty = false,
  emptyTitle = 'No chart selected',
  emptyDescription = 'Select columns and chart options to visualize your dataset.',
  exportFileName = 'insightflow-chart.png',
  children,
}) {
  const containerRef = useRef(null);

  return (
    <section className="min-w-0 rounded-card border border-surface-border bg-surface p-5">
      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <div>
          <h3 className="text-card text-ink-primary">{title}</h3>
          {subtitle && <p className="text-xs text-ink-muted">{subtitle}</p>}
        </div>

        {!loading && !error && !isEmpty && (
          <button
            type="button"
            onClick={() => exportChartContainerAsPng(containerRef.current, exportFileName)}
            className="rounded-control border border-surface-border px-3 py-1.5 text-xs font-medium text-ink-secondary hover:bg-surface-elevated hover:text-ink-primary"
          >
            Export PNG
          </button>
        )}
      </div>

      {loading && <LoadingSkeleton rows={4} label="Rendering chart..." />}
      {!loading && error && <ErrorBanner message={error} onRetry={onRetry} />}
      {!loading && !error && isEmpty && (
        <EmptyState title={emptyTitle} description={emptyDescription} />
      )}
      {!loading && !error && !isEmpty && (
        <div ref={containerRef} role="img" aria-label={title} className="w-full min-w-0">
          {children}
        </div>
      )}
    </section>
  );
}
