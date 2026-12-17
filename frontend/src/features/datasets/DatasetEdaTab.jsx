import { useCallback, useEffect, useState } from 'react';
import {
  Bar,
  BarChart,
  CartesianGrid,
  Cell,
  Line,
  LineChart,
  Pie,
  PieChart,
  ResponsiveContainer,
  Scatter,
  ScatterChart,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { generateDatasetChart, runDatasetEda } from '../../api/datasetsApi';
import ChartCard from '../../components/ChartCard';
import CorrelationHeatmap from '../../components/CorrelationHeatmap';
import ErrorBanner from '../../components/ErrorBanner';
import FilterBar from '../../components/FilterBar';
import LoadingSkeleton from '../../components/LoadingSkeleton';
import StatCard from '../../components/StatCard';

const CHART_PALETTE = ['#3b82f6', '#06b6d4', '#10b981', '#f59e0b', '#8b5cf6', '#ec4899', '#64748b', '#ef4444'];

const CHART_TYPES = [
  { value: 'bar', label: 'Bar Chart' },
  { value: 'line', label: 'Line Chart' },
  { value: 'histogram', label: 'Histogram' },
  { value: 'scatter', label: 'Scatter Plot' },
  { value: 'pie', label: 'Pie Chart' },
  { value: 'donut', label: 'Donut Chart' },
  { value: 'box', label: 'Box Summary' },
];

const AGGREGATIONS = ['count', 'sum', 'mean', 'min', 'max'];

export default function DatasetEdaTab({ datasetId, activeVersion = 0, columns = [], filters = [], onFiltersChange }) {
  const [correlationMethod, setCorrelationMethod] = useState('pearson');
  const [eda, setEda] = useState(null);
  const [loadingEda, setLoadingEda] = useState(true);
  const [edaError, setEdaError] = useState(null);

  const [chartType, setChartType] = useState('bar');
  const [xColumn, setXColumn] = useState(columns[0]?.name || '');
  const [yColumn, setYColumn] = useState('');
  const [aggregation, setAggregation] = useState('count');
  const [bins, setBins] = useState(12);
  const [chartResult, setChartResult] = useState(null);
  const [loadingChart, setLoadingChart] = useState(false);
  const [chartError, setChartError] = useState(null);
  const [hasRequestedChart, setHasRequestedChart] = useState(false);

  const effectiveXCol = xColumn || columns[0]?.name || '';

  const loadEda = useCallback(async () => {
    setLoadingEda(true);
    setEdaError(null);
    try {
      const data = await runDatasetEda(datasetId, {
        version: activeVersion,
        correlationMethod,
        filters,
      });
      setEda(data);
    } catch (err) {
      setEdaError(err.response?.data?.message || 'Failed to compute exploratory statistics.');
    } finally {
      setLoadingEda(false);
    }
  }, [datasetId, activeVersion, correlationMethod, filters]);

  useEffect(() => {
    loadEda();
  }, [loadEda]);

  const fetchChart = useCallback(async () => {
    if (!effectiveXCol) return;
    setLoadingChart(true);
    setChartError(null);
    try {
      const data = await generateDatasetChart(datasetId, {
        version: activeVersion,
        chartType,
        xColumn: effectiveXCol,
        yColumn: yColumn || undefined,
        aggregation,
        bins: Number(bins) || 12,
        filters,
      });
      setChartResult(data);
    } catch (err) {
      setChartError(err.response?.data?.message || 'Failed to generate chart data.');
    } finally {
      setLoadingChart(false);
    }
  }, [datasetId, activeVersion, chartType, effectiveXCol, yColumn, aggregation, bins, filters]);

  useEffect(() => {
    if (hasRequestedChart) {
      fetchChart();
    }
  }, [hasRequestedChart, fetchChart]);

  const handleGenerateChart = (e) => {
    e.preventDefault();
    if (hasRequestedChart) {
      fetchChart();
    } else {
      setHasRequestedChart(true);
    }
  };

  const renderCustomChartBody = () => {
    if (!chartResult || chartResult.data?.length === 0) return null;

    if (chartResult.chartType === 'bar' || chartResult.chartType === 'histogram') {
      return (
        <div className="h-72 w-full">
          <ResponsiveContainer width="100%" height="100%">
            <BarChart data={chartResult.data} margin={{ top: 10, right: 20, left: 10, bottom: 20 }}>
              <CartesianGrid strokeDasharray="3 3" stroke="#243044" />
              <XAxis dataKey="label" tick={{ fill: '#94a3b8', fontSize: 11 }} />
              <YAxis tick={{ fill: '#94a3b8', fontSize: 11 }} />
              <Tooltip />
              <Bar dataKey="value" fill="#3b82f6" radius={[4, 4, 0, 0]} />
            </BarChart>
          </ResponsiveContainer>
        </div>
      );
    }

    if (chartResult.chartType === 'line') {
      return (
        <div className="h-72 w-full">
          <ResponsiveContainer width="100%" height="100%">
            <LineChart data={chartResult.data} margin={{ top: 10, right: 20, left: 10, bottom: 20 }}>
              <CartesianGrid strokeDasharray="3 3" stroke="#243044" />
              <XAxis dataKey="label" tick={{ fill: '#94a3b8', fontSize: 11 }} />
              <YAxis tick={{ fill: '#94a3b8', fontSize: 11 }} />
              <Tooltip />
              <Line type="monotone" dataKey="value" stroke="#3b82f6" strokeWidth={2} dot={false} />
            </LineChart>
          </ResponsiveContainer>
        </div>
      );
    }

    if (chartResult.chartType === 'scatter') {
      return (
        <div className="h-72 w-full">
          <ResponsiveContainer width="100%" height="100%">
            <ScatterChart margin={{ top: 10, right: 20, left: 10, bottom: 20 }}>
              <CartesianGrid strokeDasharray="3 3" stroke="#243044" />
              <XAxis type="number" dataKey="x" name={chartResult.xColumn} tick={{ fill: '#94a3b8', fontSize: 11 }} />
              <YAxis type="number" dataKey="y" name={chartResult.yColumn} tick={{ fill: '#94a3b8', fontSize: 11 }} />
              <Tooltip cursor={{ strokeDasharray: '3 3' }} />
              <Scatter data={chartResult.data} fill="#3b82f6" />
            </ScatterChart>
          </ResponsiveContainer>
        </div>
      );
    }

    if (chartResult.chartType === 'pie' || chartResult.chartType === 'donut') {
      return (
        <div className="h-72 w-full">
          <ResponsiveContainer width="100%" height="100%">
            <PieChart>
              <Pie
                data={chartResult.data}
                dataKey="value"
                nameKey="label"
                cx="50%"
                cy="50%"
                innerRadius={chartResult.chartType === 'donut' ? 55 : 0}
                outerRadius={95}
                label={({ label }) => label}
              >
                {chartResult.data.map((_, index) => (
                  <Cell key={`slice-${index}`} fill={CHART_PALETTE[index % CHART_PALETTE.length]} />
                ))}
              </Pie>
              <Tooltip />
            </PieChart>
          </ResponsiveContainer>
        </div>
      );
    }

    if (chartResult.chartType === 'box') {
      return (
        <div className="overflow-x-auto">
          <table className="min-w-full text-left text-xs">
            <thead className="border-b border-surface-border text-ink-muted">
              <tr>
                <th className="py-2 pr-3">Group</th>
                <th className="py-2 pr-3">Count</th>
                <th className="py-2 pr-3">Min</th>
                <th className="py-2 pr-3">Q1</th>
                <th className="py-2 pr-3">Median</th>
                <th className="py-2 pr-3">Q3</th>
                <th className="py-2 pr-3">Max</th>
                <th className="py-2 pr-3">IQR</th>
                <th className="py-2 pr-3">Outliers</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-surface-border/60 font-mono text-ink-secondary">
              {(chartResult.boxSummaries || []).map((b) => (
                <tr key={b.group}>
                  <td className="py-2 pr-3 font-sans font-medium text-ink-primary">{b.group}</td>
                  <td className="py-2 pr-3">{b.count}</td>
                  <td className="py-2 pr-3">{b.min}</td>
                  <td className="py-2 pr-3">{b.q1}</td>
                  <td className="py-2 pr-3">{b.median}</td>
                  <td className="py-2 pr-3">{b.q3}</td>
                  <td className="py-2 pr-3">{b.max}</td>
                  <td className="py-2 pr-3">{b.iqr}</td>
                  <td className="py-2 pr-3">{b.outlierCount}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      );
    }

    return null;
  };

  return (
    <div className="space-y-6">
      <FilterBar
        columns={columns}
        filters={filters}
        onAddFilter={(f) => onFiltersChange?.([...filters, f])}
        onRemoveFilter={(idx) => onFiltersChange?.(filters.filter((_, i) => i !== idx))}
        onClear={() => onFiltersChange?.([])}
      />

      {loadingEda && <LoadingSkeleton rows={5} label="Calculating exploratory statistics and correlations..." />}
      {!loadingEda && edaError && <ErrorBanner message={edaError} onRetry={loadEda} />}

      {!loadingEda && !edaError && eda && (
        <>
          <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
            <StatCard label="Filtered Rows" value={`${eda.filteredRowCount} / ${eda.totalRowsBeforeFilter}`} />
            <StatCard label="Columns" value={eda.columnCount} />
            <StatCard label="Duplicate Rows (Slice)" value={eda.duplicateRowCount} />
            <StatCard label="Excluded ID Columns" value={eda.excludedIdColumns?.length || 0} />
          </div>

          {eda.numericStats?.length > 0 && (
            <section className="rounded-card border border-surface-border bg-surface p-5">
              <h3 className="mb-3 text-card text-ink-primary">Numeric Column Statistics (Sample ddof=1)</h3>
              <div className="overflow-x-auto">
                <table className="min-w-full text-left text-xs">
                  <thead className="border-b border-surface-border text-ink-muted">
                    <tr>
                      <th className="py-2 pr-3">Column</th>
                      <th className="py-2 pr-3">Valid</th>
                      <th className="py-2 pr-3">Missing</th>
                      <th className="py-2 pr-3">Mean</th>
                      <th className="py-2 pr-3">Median</th>
                      <th className="py-2 pr-3">Std Dev</th>
                      <th className="py-2 pr-3">Min / Max</th>
                      <th className="py-2 pr-3">Q1 / Q3</th>
                      <th className="py-2 pr-3">Skewness</th>
                      <th className="py-2 pr-3">IQR Outliers</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-surface-border/60 font-mono text-ink-secondary">
                    {eda.numericStats.map((s) => (
                      <tr key={s.column}>
                        <td className="py-2 pr-3 font-sans font-medium text-ink-primary">{s.column}</td>
                        <td className="py-2 pr-3">{s.count}</td>
                        <td className="py-2 pr-3">{s.missingCount} ({s.missingPercent}%)</td>
                        <td className="py-2 pr-3">{s.mean ?? '—'}</td>
                        <td className="py-2 pr-3">{s.median ?? '—'}</td>
                        <td className="py-2 pr-3">{s.stdDev ?? '—'}</td>
                        <td className="py-2 pr-3">{s.min ?? '—'} / {s.max ?? '—'}</td>
                        <td className="py-2 pr-3">{s.q1 ?? '—'} / {s.q3 ?? '—'}</td>
                        <td className="py-2 pr-3">{s.skewness ?? '—'}</td>
                        <td className="py-2 pr-3">{s.outlierCount} ({s.outlierPercent}%)</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </section>
          )}

          {eda.categoricalStats?.length > 0 && (
            <section className="rounded-card border border-surface-border bg-surface p-5">
              <h3 className="mb-3 text-card text-ink-primary">Categorical & Boolean Summary</h3>
              <div className="overflow-x-auto">
                <table className="min-w-full text-left text-xs">
                  <thead className="border-b border-surface-border text-ink-muted">
                    <tr>
                      <th className="py-2 pr-4">Column</th>
                      <th className="py-2 pr-4">Valid</th>
                      <th className="py-2 pr-4">Unique</th>
                      <th className="py-2 pr-4">Mode</th>
                      <th className="py-2 pr-4">Top Categories</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-surface-border/60 text-ink-secondary">
                    {eda.categoricalStats.map((c) => (
                      <tr key={c.column}>
                        <td className="py-2 pr-4 font-medium text-ink-primary">{c.column}</td>
                        <td className="py-2 pr-4 font-mono">{c.count}</td>
                        <td className="py-2 pr-4 font-mono">{c.uniqueCount}</td>
                        <td className="py-2 pr-4">{c.mode ?? '—'}</td>
                        <td className="py-2 pr-4">
                          {(c.topCategories || [])
                            .slice(0, 3)
                            .map((t) => `${t.value} (${t.percent}%)`)
                            .join(', ') || '—'}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </section>
          )}

          <div className="space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <p className="text-xs text-ink-muted">
                Correlation measures association only and does not establish causation.
              </p>
              <div className="flex items-center gap-2">
                <label htmlFor="corr-method" className="text-xs text-ink-muted">
                  Method:
                </label>
                <select
                  id="corr-method"
                  value={correlationMethod}
                  onChange={(e) => setCorrelationMethod(e.target.value)}
                  className="rounded-control border border-surface-border bg-surface px-3 py-1 text-xs text-ink-primary"
                >
                  <option value="pearson">Pearson</option>
                  <option value="spearman">Spearman (Rank)</option>
                </select>
              </div>
            </div>

            <ChartCard
              title={`Correlation Matrix (${correlationMethod === 'spearman' ? 'Spearman Rank' : 'Pearson'})`}
              subtitle={
                eda.correlation?.truncated
                  ? 'Showing first 25 eligible numeric columns in CSV header order.'
                  : 'Numeric non-ID columns with non-zero variance.'
              }
              isEmpty={!eda.correlation?.columns || eda.correlation.columns.length < 2}
              emptyTitle="No correlation matrix available"
              emptyDescription="At least two non-ID numeric columns with variance are required."
              exportFileName={`correlation-${correlationMethod}-v${activeVersion}.png`}
            >
              <CorrelationHeatmap columns={eda.correlation?.columns || []} matrix={eda.correlation?.matrix || []} />
            </ChartCard>
          </div>

          {eda.distributions?.length > 0 && (
            <section className="space-y-3">
              <h3 className="text-card text-ink-primary">Column Distributions</h3>
              <div className="grid gap-4 lg:grid-cols-2">
                {eda.distributions.map((dist) => {
                  const chartData =
                    dist.kind === 'histogram'
                      ? (dist.bins || []).map((b) => ({ label: b.label, value: b.count }))
                      : (dist.categories || []).map((c) => ({ label: c.value, value: c.count }));
                  return (
                    <ChartCard
                      key={dist.column}
                      title={`${dist.column} (${dist.kind === 'histogram' ? 'Histogram' : 'Top Categories'})`}
                      isEmpty={chartData.length === 0}
                      exportFileName={`dist-${dist.column}-v${activeVersion}.png`}
                    >
                      <div className="h-56 w-full">
                        <ResponsiveContainer width="100%" height="100%">
                          <BarChart data={chartData} margin={{ top: 8, right: 12, left: 0, bottom: 16 }}>
                            <CartesianGrid strokeDasharray="3 3" stroke="#243044" />
                            <XAxis dataKey="label" tick={{ fill: '#94a3b8', fontSize: 10 }} />
                            <YAxis tick={{ fill: '#94a3b8', fontSize: 10 }} />
                            <Tooltip />
                            <Bar dataKey="value" fill="#06b6d4" radius={[3, 3, 0, 0]} />
                          </BarChart>
                        </ResponsiveContainer>
                      </div>
                    </ChartCard>
                  );
                })}
              </div>
            </section>
          )}
        </>
      )}

      <section className="space-y-4 rounded-card border border-surface-border bg-surface p-5">
        <div>
          <h3 className="text-card text-ink-primary">Interactive Chart Builder</h3>
          <p className="text-xs text-ink-muted">
            Select chart type, columns, and aggregation. Active filters above automatically apply to generated charts.
          </p>
        </div>

        <form onSubmit={handleGenerateChart} className="grid gap-3 sm:grid-cols-2 lg:grid-cols-6">
          <div>
            <label htmlFor="chart-type" className="mb-1 block text-xs text-ink-muted">
              Chart Type
            </label>
            <select
              id="chart-type"
              value={chartType}
              onChange={(e) => setChartType(e.target.value)}
              className="w-full rounded-control border border-surface-border bg-canvas px-3 py-2 text-sm text-ink-primary"
            >
              {CHART_TYPES.map((t) => (
                <option key={t.value} value={t.value}>
                  {t.label}
                </option>
              ))}
            </select>
          </div>

          <div>
            <label htmlFor="chart-x" className="mb-1 block text-xs text-ink-muted">
              X Column
            </label>
            <select
              id="chart-x"
              value={effectiveXCol}
              onChange={(e) => setXColumn(e.target.value)}
              className="w-full rounded-control border border-surface-border bg-canvas px-3 py-2 text-sm text-ink-primary"
            >
              {columns.map((c) => (
                <option key={c.name} value={c.name}>
                  {c.name}
                </option>
              ))}
            </select>
          </div>

          {chartType !== 'histogram' && (
            <div>
              <label htmlFor="chart-y" className="mb-1 block text-xs text-ink-muted">
                Y Column {chartType === 'scatter' ? '(Required)' : '(Optional)'}
              </label>
              <select
                id="chart-y"
                value={yColumn}
                onChange={(e) => setYColumn(e.target.value)}
                className="w-full rounded-control border border-surface-border bg-canvas px-3 py-2 text-sm text-ink-primary"
              >
                <option value="">None (Row count)</option>
                {columns.map((c) => (
                  <option key={c.name} value={c.name}>
                    {c.name}
                  </option>
                ))}
              </select>
            </div>
          )}

          {['bar', 'line', 'pie', 'donut'].includes(chartType) && (
            <div>
              <label htmlFor="chart-agg" className="mb-1 block text-xs text-ink-muted">
                Aggregation
              </label>
              <select
                id="chart-agg"
                value={aggregation}
                onChange={(e) => setAggregation(e.target.value)}
                className="w-full rounded-control border border-surface-border bg-canvas px-3 py-2 text-sm text-ink-primary"
              >
                {AGGREGATIONS.map((a) => (
                  <option key={a} value={a}>
                    {a}
                  </option>
                ))}
              </select>
            </div>
          )}

          {chartType === 'histogram' && (
            <div>
              <label htmlFor="chart-bins" className="mb-1 block text-xs text-ink-muted">
                Bins (5–50)
              </label>
              <input
                id="chart-bins"
                type="number"
                min="5"
                max="50"
                value={bins}
                onChange={(e) => setBins(e.target.value)}
                className="w-full rounded-control border border-surface-border bg-canvas px-3 py-2 text-sm text-ink-primary"
              />
            </div>
          )}

          <div className="flex items-end">
            <button
              type="submit"
              disabled={!effectiveXCol || loadingChart}
              className="w-full rounded-control bg-accent px-4 py-2 text-sm font-medium text-white hover:bg-accent-hover disabled:opacity-40"
            >
              {loadingChart ? 'Generating...' : 'Generate Chart'}
            </button>
          </div>
        </form>

        <ChartCard
          title={
            chartResult
              ? `${chartResult.chartType.toUpperCase()}: ${chartResult.xColumn}${
                  chartResult.yColumn ? ` vs ${chartResult.yColumn}` : ''
                }`
              : 'Interactive Chart'
          }
          subtitle={
            chartResult
              ? [
                  `Matched rows: ${chartResult.filteredRowCount}`,
                  chartResult.excludedMissingCount > 0
                    ? `Excluded missing: ${chartResult.excludedMissingCount}`
                    : null,
                  chartResult.bucketGranularity && chartResult.bucketGranularity !== 'exact'
                    ? `Bucketed by ${chartResult.bucketGranularity} (${chartResult.returnedPoints} points from ${chartResult.originalDistinctPoints})`
                    : null,
                  chartResult.sampled
                    ? `Deterministically sampled ${chartResult.returnedPoints} of ${chartResult.totalMatchingPoints} points`
                    : null,
                ]
                  .filter(Boolean)
                  .join(' • ')
              : undefined
          }
          loading={loadingChart}
          error={chartError}
          onRetry={fetchChart}
          isEmpty={!chartResult || !chartResult.data || chartResult.data.length === 0}
          emptyTitle={hasRequestedChart ? 'No chart points match active filters' : 'No chart selected'}
          emptyDescription={
            hasRequestedChart
              ? 'Relax your filters or choose columns with valid non-missing values.'
              : 'Select columns and chart options above to visualize your dataset.'
          }
          exportFileName={`chart-${chartType}-${effectiveXCol}-v${activeVersion}.png`}
        >
          {renderCustomChartBody()}
        </ChartCard>
      </section>
    </div>
  );
}
