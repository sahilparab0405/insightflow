import { useCallback, useEffect, useRef, useState } from 'react';
import {
  downloadReportPdf,
  exportDatasetSummary,
  extractApiErrorMessage,
  formatBytes,
  generateDatasetReport,
  listReports,
} from '../../api/reportsApi';
import DataTable from '../../components/DataTable';
import ErrorBanner from '../../components/ErrorBanner';
import FilterBar from '../../components/FilterBar';
import { useToast } from '../../context/ToastContext';

const CHART_TYPES = ['bar', 'line', 'histogram', 'scatter', 'pie', 'donut', 'box'];
const AGGREGATIONS = ['count', 'sum', 'mean', 'min', 'max'];

export default function DatasetReportsTab({
  datasetId,
  activeVersion = 0,
  columns = [],
  filters = [],
  onFiltersChange,
}) {
  const { addToast } = useToast();

  const [title, setTitle] = useState('');
  const [includeRawStats, setIncludeRawStats] = useState(true);
  const [includeInsights, setIncludeInsights] = useState(true);
  const [charts, setCharts] = useState([]);
  const [newChart, setNewChart] = useState({
    chartType: 'bar',
    xColumn: '',
    yColumn: '',
    aggregation: 'count',
  });

  const [generatingPdf, setGeneratingPdf] = useState(false);
  const [exportingFormat, setExportingFormat] = useState(null);
  const [downloadingId, setDownloadingId] = useState(null);
  const [actionError, setActionError] = useState(null);

  const [reports, setReports] = useState([]);
  const [reportsPage, setReportsPage] = useState(0);
  const [totalPages, setTotalPages] = useState(0);
  const [loadingReports, setLoadingReports] = useState(true);
  const [reportsError, setReportsError] = useState(null);

  const listReqIdRef = useRef(0);

  const columnNames = columns.map((c) => c.name);
  const numericColumnNames = columns.filter((c) => c.detectedType === 'NUMERIC').map((c) => c.name);

  useEffect(() => {
    if (columnNames.length > 0 && !newChart.xColumn) {
      setNewChart((prev) => ({ ...prev, xColumn: columnNames[0] }));
    }
  }, [columnNames, newChart.xColumn]);

  const loadDatasetReports = useCallback(async () => {
    const reqId = ++listReqIdRef.current;
    setLoadingReports(true);
    setReportsError(null);
    try {
      const data = await listReports({ datasetId, page: reportsPage, size: 10 });
      if (reqId !== listReqIdRef.current) return;
      setReports(data.content || []);
      setTotalPages(data.totalPages || 0);
    } catch (err) {
      if (reqId !== listReqIdRef.current) return;
      setReportsError(err.response?.data?.message || 'Failed to load reports for this dataset.');
    } finally {
      if (reqId === listReqIdRef.current) {
        setLoadingReports(false);
      }
    }
  }, [datasetId, reportsPage]);

  useEffect(() => {
    loadDatasetReports();
  }, [loadDatasetReports]);

  const handleAddChart = () => {
    if (!newChart.xColumn || charts.length >= 4) return;
    const spec = {
      chartType: newChart.chartType,
      xColumn: newChart.xColumn,
      aggregation: newChart.aggregation,
      bins: 12,
    };
    if (newChart.yColumn) {
      spec.yColumn = newChart.yColumn;
    }
    setCharts((prev) => [...prev, spec]);
  };

  const handleRemoveChart = (idx) => {
    setCharts((prev) => prev.filter((_, i) => i !== idx));
  };

  const handleExportSummary = async (format) => {
    setExportingFormat(format);
    setActionError(null);
    try {
      const downloadedName = await exportDatasetSummary(datasetId, {
        format,
        datasetVersion: activeVersion,
        filters,
      });
      addToast({
        variant: 'success',
        title: `${format.toUpperCase()} summary exported`,
        message: `Downloaded ${downloadedName}.`,
      });
    } catch (err) {
      const msg = await extractApiErrorMessage(
        err,
        `Failed to export ${format.toUpperCase()} analytical summary.`
      );
      setActionError(msg);
    } finally {
      setExportingFormat(null);
    }
  };

  const handleGeneratePdf = async (e) => {
    e.preventDefault();
    setGeneratingPdf(true);
    setActionError(null);
    try {
      const created = await generateDatasetReport(datasetId, {
        datasetVersion: activeVersion,
        title,
        includeRawStats,
        includeInsights,
        charts,
        filters,
      });
      addToast({
        variant: 'success',
        title: 'PDF report generated',
        message: `Saved ${created.fileName} (v${created.datasetVersion}).`,
      });
      setTitle('');
      if (reportsPage !== 0) {
        setReportsPage(0);
      } else {
        await loadDatasetReports();
      }
      await downloadReportPdf(created.id, created.fileName);
    } catch (err) {
      const msg = await extractApiErrorMessage(err, 'Failed to generate PDF report.');
      setActionError(msg);
    } finally {
      setGeneratingPdf(false);
    }
  };

  const handleDownloadRow = async (row) => {
    setDownloadingId(row.id);
    setActionError(null);
    try {
      await downloadReportPdf(row.id, row.fileName);
    } catch (err) {
      const msg = await extractApiErrorMessage(err, 'Failed to download PDF report.');
      setActionError(msg);
    } finally {
      setDownloadingId(null);
    }
  };

  const reportColumns = [
    { key: 'fileName', label: 'Report File' },
    {
      key: 'datasetVersion',
      label: 'Version',
      render: (row) => (
        <span className="rounded-badge bg-surface-elevated px-2 py-0.5 font-mono text-xs text-ink-primary">
          v{row.datasetVersion}
        </span>
      ),
    },
    {
      key: 'sizeBytes',
      label: 'Size',
      render: (row) => formatBytes(row.sizeBytes),
    },
    {
      key: 'createdAt',
      label: 'Created',
      render: (row) => (row.createdAt ? new Date(row.createdAt).toLocaleString() : '—'),
    },
    {
      key: 'actions',
      label: 'Download',
      render: (row) => (
        <button
          type="button"
          onClick={() => handleDownloadRow(row)}
          disabled={downloadingId === row.id}
          className="rounded-control border border-accent/40 px-2.5 py-1 text-xs font-medium text-accent hover:bg-accent/10 disabled:opacity-50"
        >
          {downloadingId === row.id ? 'Downloading...' : 'Download PDF'}
        </button>
      ),
    },
  ];

  return (
    <div className="space-y-6">
      <FilterBar
        columns={columns}
        filters={filters}
        onAddFilter={(f) => onFiltersChange?.([...filters, f])}
        onRemoveFilter={(idx) => onFiltersChange?.(filters.filter((_, i) => i !== idx))}
        onClear={() => onFiltersChange?.([])}
      />

      {actionError && <ErrorBanner message={actionError} />}

      <div className="grid gap-6 lg:grid-cols-2">
        {/* Analytical Summary Export Card */}
        <section className="rounded-card border border-surface-border bg-surface p-5">
          <h3 className="text-section text-ink-primary">Analytical Summary Exports</h3>
          <p className="mt-1 text-sm text-ink-muted">
            Export profile metrics, statistics, correlations, and deterministic insights for{' '}
            <span className="font-mono text-ink-primary">v{activeVersion}</span> with your active filters.
          </p>
          <div className="mt-4 flex flex-wrap gap-3">
            <button
              type="button"
              onClick={() => handleExportSummary('csv')}
              disabled={exportingFormat !== null}
              className="rounded-control bg-accent px-4 py-2 text-sm font-medium text-white hover:opacity-95 disabled:opacity-50"
            >
              {exportingFormat === 'csv' ? 'Exporting CSV...' : 'Export CSV Summary'}
            </button>
            <button
              type="button"
              onClick={() => handleExportSummary('json')}
              disabled={exportingFormat !== null}
              className="rounded-control border border-surface-border px-4 py-2 text-sm font-medium text-ink-primary hover:bg-surface-elevated disabled:opacity-50"
            >
              {exportingFormat === 'json' ? 'Exporting JSON...' : 'Export JSON Summary'}
            </button>
          </div>
          <p className="mt-3 text-xs text-ink-muted">
            CSV exports neutralize spreadsheet formula prefixes while keeping valid negative numbers intact.
          </p>
        </section>

        {/* PDF Report Builder Card */}
        <section className="rounded-card border border-surface-border bg-surface p-5">
          <h3 className="text-section text-ink-primary">Generate PDF Report</h3>
          <p className="mt-1 text-sm text-ink-muted">
            Creates a saved PDF snapshot for <span className="font-mono text-ink-primary">v{activeVersion}</span>.
          </p>

          <form onSubmit={handleGeneratePdf} className="mt-4 space-y-4">
            <div>
              <label htmlFor="report-title" className="block text-xs font-medium text-ink-secondary">
                Custom Report Title (optional)
              </label>
              <input
                id="report-title"
                type="text"
                maxLength={200}
                value={title}
                onChange={(e) => setTitle(e.target.value)}
                placeholder="e.g. Q4 Revenue & Data Quality Report"
                className="mt-1 w-full rounded-control border border-surface-border bg-surface-elevated px-3 py-2 text-sm text-ink-primary"
              />
            </div>

            <div className="flex flex-wrap gap-4">
              <label className="flex items-center gap-2 text-sm text-ink-primary">
                <input
                  type="checkbox"
                  checked={includeRawStats}
                  onChange={(e) => setIncludeRawStats(e.target.checked)}
                />
                Include Statistical Summary
              </label>
              <label className="flex items-center gap-2 text-sm text-ink-primary">
                <input
                  type="checkbox"
                  checked={includeInsights}
                  onChange={(e) => setIncludeInsights(e.target.checked)}
                />
                Include Deterministic Insights
              </label>
            </div>

            <div className="rounded-control border border-surface-border bg-surface-elevated/60 p-3">
              <div className="flex items-center justify-between gap-2">
                <span className="text-xs font-medium text-ink-primary">
                  Report Charts ({charts.length}/4 selected)
                </span>
                <span className="text-xs text-ink-muted">
                  Leave empty to auto-include default distributions
                </span>
              </div>

              <div className="mt-2 grid gap-2 sm:grid-cols-4">
                <select
                  aria-label="Chart type"
                  value={newChart.chartType}
                  onChange={(e) => setNewChart((p) => ({ ...p, chartType: e.target.value }))}
                  className="rounded-control border border-surface-border bg-surface px-2 py-1.5 text-xs text-ink-primary"
                >
                  {CHART_TYPES.map((ct) => (
                    <option key={ct} value={ct}>
                      {ct}
                    </option>
                  ))}
                </select>
                <select
                  aria-label="X column"
                  value={newChart.xColumn}
                  onChange={(e) => setNewChart((p) => ({ ...p, xColumn: e.target.value }))}
                  className="rounded-control border border-surface-border bg-surface px-2 py-1.5 text-xs text-ink-primary"
                >
                  {columnNames.map((name) => (
                    <option key={name} value={name}>
                      {name}
                    </option>
                  ))}
                </select>
                <select
                  aria-label="Y column"
                  value={newChart.yColumn}
                  onChange={(e) => setNewChart((p) => ({ ...p, yColumn: e.target.value }))}
                  className="rounded-control border border-surface-border bg-surface px-2 py-1.5 text-xs text-ink-primary"
                >
                  <option value="">Y (optional)</option>
                  {numericColumnNames.map((name) => (
                    <option key={name} value={name}>
                      {name}
                    </option>
                  ))}
                </select>
                <div className="flex gap-1.5">
                  <select
                    aria-label="Aggregation"
                    value={newChart.aggregation}
                    onChange={(e) => setNewChart((p) => ({ ...p, aggregation: e.target.value }))}
                    className="flex-1 rounded-control border border-surface-border bg-surface px-2 py-1.5 text-xs text-ink-primary"
                  >
                    {AGGREGATIONS.map((agg) => (
                      <option key={agg} value={agg}>
                        {agg}
                      </option>
                    ))}
                  </select>
                  <button
                    type="button"
                    onClick={handleAddChart}
                    disabled={!newChart.xColumn || charts.length >= 4}
                    className="rounded-control border border-surface-border bg-surface px-2.5 py-1.5 text-xs font-medium text-ink-primary hover:bg-surface-elevated disabled:opacity-50"
                  >
                    Add
                  </button>
                </div>
              </div>

              {charts.length > 0 && (
                <ul className="mt-2 flex flex-wrap gap-2">
                  {charts.map((c, idx) => (
                    <li
                      key={`${c.chartType}-${c.xColumn}-${idx}`}
                      className="flex items-center gap-2 rounded-badge border border-surface-border bg-surface px-2.5 py-1 text-xs text-ink-primary"
                    >
                      <span>
                        {c.chartType}: {c.xColumn}
                        {c.yColumn ? ` / ${c.yColumn}` : ''}
                      </span>
                      <button
                        type="button"
                        onClick={() => handleRemoveChart(idx)}
                        aria-label={`Remove chart ${idx + 1}`}
                        className="text-status-danger hover:underline"
                      >
                        ×
                      </button>
                    </li>
                  ))}
                </ul>
              )}
            </div>

            <button
              type="submit"
              disabled={generatingPdf}
              className="rounded-control bg-accent px-4 py-2 text-sm font-medium text-white hover:opacity-95 disabled:opacity-50"
            >
              {generatingPdf ? 'Generating PDF Report...' : 'Generate PDF Report'}
            </button>
          </form>
        </section>
      </div>

      {/* Dataset Reports History */}
      <section className="space-y-3">
        <h3 className="text-section text-ink-primary">Generated Reports for This Dataset</h3>
        <DataTable
          columns={reportColumns}
          rows={reports}
          loading={loadingReports}
          error={reportsError}
          onRetry={loadDatasetReports}
          page={reportsPage}
          totalPages={totalPages}
          onPageChange={setReportsPage}
          emptyTitle="No reports exported for this dataset"
          emptyDescription="Use Generate PDF Report above to save a downloadable report for this dataset version."
        />
      </section>
    </div>
  );
}
