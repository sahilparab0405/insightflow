const SEVERITY_STYLES = {
  INFO: 'border-status-info/40 bg-status-info/10 text-status-info',
  WARNING: 'border-status-warning/40 bg-status-warning/10 text-status-warning',
  CRITICAL: 'border-status-danger/40 bg-status-danger/10 text-status-danger',
};

export default function InsightCard({ insight }) {
  if (!insight) return null;

  const severity = (insight.severity || 'INFO').toUpperCase();
  const badgeStyle = SEVERITY_STYLES[severity] || SEVERITY_STYLES.INFO;

  return (
    <article className="rounded-card border border-surface-border bg-surface p-5">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="text-card text-ink-primary">{insight.title}</h3>
        <span className={`rounded-pill border px-2.5 py-0.5 text-xs font-semibold ${badgeStyle}`}>
          {severity}
        </span>
      </div>

      <p className="mt-2 text-sm text-ink-secondary">{insight.description}</p>

      {Array.isArray(insight.columns) && insight.columns.length > 0 && (
        <div className="mt-3 flex flex-wrap gap-1.5">
          {insight.columns.map((col) => (
            <span
              key={col}
              className="rounded-pill border border-surface-border bg-surface-elevated px-2.5 py-0.5 font-mono text-xs text-ink-secondary"
            >
              {col}
            </span>
          ))}
        </div>
      )}

      {insight.evidence && Object.keys(insight.evidence).length > 0 && (
        <div className="mt-3 rounded-control bg-surface-elevated p-3 font-mono text-xs text-ink-muted">
          {Object.entries(insight.evidence)
            .map(([k, v]) => `${k}: ${v}`)
            .join(' · ')}
        </div>
      )}

      {insight.suggestion && (
        <p className="mt-3 text-xs text-ink-muted">
          <span className="font-semibold text-ink-secondary">Suggested action:</span>{' '}
          {insight.suggestion}
        </p>
      )}
    </article>
  );
}
