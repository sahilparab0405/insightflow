import { useCallback, useEffect, useMemo, useState } from 'react';
import { generateDatasetInsights, getDatasetInsights } from '../../api/datasetsApi';
import EmptyState from '../../components/EmptyState';
import ErrorBanner from '../../components/ErrorBanner';
import FilterBar from '../../components/FilterBar';
import InsightCard from '../../components/InsightCard';
import LoadingSkeleton from '../../components/LoadingSkeleton';
import StatCard from '../../components/StatCard';

const SEVERITY_FILTERS = ['ALL', 'CRITICAL', 'WARNING', 'INFO'];

function normalizeFiltersKey(list) {
  if (!Array.isArray(list) || list.length === 0) return '[]';
  return JSON.stringify(
    list.map((f) => ({
      column: f.column || '',
      operator: f.operator || '',
      value: f.value ?? '',
      valueTo: f.valueTo ?? null,
    }))
  );
}

function formatFilterSummary(list) {
  if (!Array.isArray(list) || list.length === 0) {
    return 'All rows (no filters)';
  }
  return list
    .map((f) =>
      f.valueTo ? `${f.column} ${f.operator} ${f.value}..${f.valueTo}` : `${f.column} ${f.operator} ${f.value}`
    )
    .join(', ');
}

export default function DatasetInsightsTab({ datasetId, activeVersion = 0, columns = [], filters = [], onFiltersChange }) {
  const [insightsData, setInsightsData] = useState(null);
  const [loading, setLoading] = useState(true);
  const [generating, setGenerating] = useState(false);
  const [error, setError] = useState(null);
  const [severityFilter, setSeverityFilter] = useState('ALL');

  const loadLatestInsights = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await getDatasetInsights(datasetId, { version: activeVersion });
      setInsightsData(data);
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load persisted insights.');
    } finally {
      setLoading(false);
    }
  }, [datasetId, activeVersion]);

  useEffect(() => {
    loadLatestInsights();
  }, [loadLatestInsights]);

  const handleGenerate = async () => {
    setGenerating(true);
    setError(null);
    try {
      const data = await generateDatasetInsights(datasetId, {
        version: activeVersion,
        filters,
      });
      setInsightsData(data);
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to generate deterministic insights.');
    } finally {
      setGenerating(false);
    }
  };

  const handleAddFilter = (newFilter) => {
    onFiltersChange?.([...(filters || []), newFilter]);
  };

  const handleRemoveFilter = (idx) => {
    onFiltersChange?.((filters || []).filter((_, i) => i !== idx));
  };

  const handleClearFilters = () => {
    onFiltersChange?.([]);
  };

  const storedFilters = insightsData?.filters || [];
  const filtersMismatch = Boolean(
    insightsData?.generated && normalizeFiltersKey(storedFilters) !== normalizeFiltersKey(filters)
  );

  const allInsights = useMemo(() => insightsData?.insights || [], [insightsData]);

  const severityCounts = useMemo(() => {
    const counts = { ALL: allInsights.length, CRITICAL: 0, WARNING: 0, INFO: 0 };
    for (const item of allInsights) {
      const sev = (item.severity || 'INFO').toUpperCase();
      if (counts[sev] !== undefined) {
        counts[sev] += 1;
      }
    }
    return counts;
  }, [allInsights]);

  const visibleInsights = useMemo(() => {
    if (severityFilter === 'ALL') return allInsights;
    return allInsights.filter((item) => (item.severity || 'INFO').toUpperCase() === severityFilter);
  }, [allInsights, severityFilter]);

  if (loading) {
    return <LoadingSkeleton rows={4} />;
  }

  return (
    <div className="space-y-6">
      {error && <ErrorBanner message={error} onRetry={loadLatestInsights} />}

      <div className="flex flex-wrap items-center justify-between gap-3 rounded-card border border-surface-border bg-surface p-4">
        <div>
          <h2 className="text-section text-ink-primary">Deterministic Insights Engine</h2>
          <p className="mt-0.5 text-xs text-ink-muted">
            Rule-based checks on active version v{activeVersion}. Insights recommend actions without altering data automatically.
          </p>
        </div>
        <button
          type="button"
          onClick={handleGenerate}
          disabled={generating}
          className="rounded-control bg-accent px-4 py-2 text-sm font-medium text-white transition-colors hover:bg-accent-hover disabled:opacity-50"
        >
          {generating ? 'Analyzing...' : insightsData?.generated ? 'Re-run Insights' : 'Generate Insights'}
        </button>
      </div>

      <FilterBar
        columns={columns}
        filters={filters}
        onAddFilter={handleAddFilter}
        onRemoveFilter={handleRemoveFilter}
        onClear={handleClearFilters}
      />

      {filtersMismatch && (
        <div
          role="status"
          className="flex flex-wrap items-center justify-between gap-3 rounded-card border border-status-warning/40 bg-status-warning/10 p-4 text-sm text-ink-primary"
        >
          <div>
            <p className="font-semibold text-status-warning">Filter context differs from displayed insights</p>
            <p className="mt-0.5 text-xs text-ink-secondary">
              Displayed insights were generated using: <span className="font-mono">{formatFilterSummary(storedFilters)}</span>.
              Current active filters: <span className="font-mono">{formatFilterSummary(filters)}</span>.
            </p>
          </div>
          <div className="flex flex-wrap gap-2">
            <button
              type="button"
              onClick={() => onFiltersChange?.(storedFilters)}
              className="rounded-control border border-surface-border bg-surface px-3 py-1.5 text-xs font-medium text-ink-primary hover:bg-surface-elevated"
            >
              Restore Saved Filters
            </button>
            <button
              type="button"
              onClick={handleGenerate}
              disabled={generating}
              className="rounded-control bg-accent px-3 py-1.5 text-xs font-medium text-white hover:bg-accent-hover disabled:opacity-50"
            >
              Re-run With Current Filters
            </button>
          </div>
        </div>
      )}

      {!insightsData?.generated ? (
        <EmptyState
          title={`No insights generated yet for v${activeVersion}`}
          description="Click Generate Insights to run rule-based quality, outlier, skewness, trend, dominance, and correlation checks."
          actionLabel={generating ? 'Analyzing...' : 'Generate Insights'}
          onAction={handleGenerate}
        />
      ) : (
        <div className="space-y-5">
          <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
            <StatCard label="Total Insights" value={severityCounts.ALL} />
            <StatCard label="Critical Findings" value={severityCounts.CRITICAL} />
            <StatCard label="Warnings" value={severityCounts.WARNING} />
            <StatCard
              label="Generated At"
              value={insightsData.generatedAt ? new Date(insightsData.generatedAt).toLocaleString() : '—'}
            />
          </div>

          <div className="flex flex-wrap items-center justify-between gap-2 rounded-card border border-surface-border bg-surface-elevated px-4 py-2.5 text-xs text-ink-secondary">
            <span>
              Run scope: <span className="font-mono text-ink-primary">{formatFilterSummary(storedFilters)}</span>
            </span>
            {Array.isArray(insightsData.excludedIdColumns) && insightsData.excludedIdColumns.length > 0 && (
              <span>
                Excluded ID-like columns:{' '}
                <span className="font-mono text-ink-primary">{insightsData.excludedIdColumns.join(', ')}</span>
              </span>
            )}
          </div>

          <div className="flex flex-wrap gap-2" role="group" aria-label="Filter insights by severity">
            {SEVERITY_FILTERS.map((sev) => (
              <button
                key={sev}
                type="button"
                onClick={() => setSeverityFilter(sev)}
                className={`rounded-pill border px-3 py-1 text-xs font-medium transition-colors ${
                  severityFilter === sev
                    ? 'border-accent bg-accent/15 text-accent'
                    : 'border-surface-border bg-surface text-ink-muted hover:text-ink-primary'
                }`}
              >
                {sev} ({severityCounts[sev]})
              </button>
            ))}
          </div>

          {allInsights.length === 0 ? (
            <EmptyState
              title="No issues or strong patterns detected"
              description={`Deterministic rules ran on version v${activeVersion} with no threshold breaches found.`}
            />
          ) : visibleInsights.length === 0 ? (
            <EmptyState
              title={`No ${severityFilter} insights`}
              description="Switch to ALL or another severity level to inspect the remaining findings."
            />
          ) : (
            <div className="space-y-3">
              {visibleInsights.map((insight, index) => (
                <InsightCard key={insight.id ?? `${insight.type}-${index}`} insight={insight} />
              ))}
            </div>
          )}
        </div>
      )}
    </div>
  );
}
