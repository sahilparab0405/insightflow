import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import {
  Bar,
  BarChart,
  CartesianGrid,
  Cell,
  Pie,
  PieChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { fetchSystemHealth } from '../../api/client';
import { getDashboardSummary, listAnalyses } from '../../api/dashboardApi';
import { listDatasets, uploadDataset } from '../../api/datasetsApi';
import ChartCard from '../../components/ChartCard';
import DataTable from '../../components/DataTable';
import EmptyState from '../../components/EmptyState';
import ErrorBanner from '../../components/ErrorBanner';
import LoadingSkeleton from '../../components/LoadingSkeleton';
import StatCard from '../../components/StatCard';
import UploadDropzone from '../../components/UploadDropzone';
import { useToast } from '../../context/ToastContext';

const ANALYSIS_TYPES = ['PROFILE', 'CLEANING', 'EDA', 'CHART', 'INSIGHTS'];
const ANALYSIS_STATUSES = ['COMPLETED', 'RUNNING', 'FAILED'];

const SEVERITY_BADGES = {
  CRITICAL: 'border-status-danger/40 bg-status-danger/10 text-status-danger',
  WARNING: 'border-status-warning/40 bg-status-warning/10 text-status-warning',
  INFO: 'border-status-info/40 bg-status-info/10 text-status-info',
};

const SEVERITY_COLORS = {
  CRITICAL: '#ef4444',
  WARNING: '#f59e0b',
  INFO: '#3b82f6',
};

function formatBytes(bytes) {
  if (bytes == null) return '—';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

export default function DashboardPage() {
  const { addToast } = useToast();

  const [healthStatus, setHealthStatus] = useState(null);
  const latestSummaryReqIdRef = useRef(0);
  const [summary, setSummary] = useState(null);
  const [loadingSummary, setLoadingSummary] = useState(true);
  const [summaryError, setSummaryError] = useState(null);

  const latestDatasetOptionsReqIdRef = useRef(0);
  const [datasetOptions, setDatasetOptions] = useState([]);
  const [loadingDatasetOptions, setLoadingDatasetOptions] = useState(true);
  const [datasetOptionsError, setDatasetOptionsError] = useState(null);

  const [analysesQuery, setAnalysesQuery] = useState({
    datasetId: '',
    type: '',
    status: '',
    page: 0,
    refreshTick: 0,
  });
  const latestAnalysesReqIdRef = useRef(0);
  const [analyses, setAnalyses] = useState([]);
  const [analysesTotalPages, setAnalysesTotalPages] = useState(0);
  const [loadingAnalyses, setLoadingAnalyses] = useState(true);
  const [analysesError, setAnalysesError] = useState(null);

  const [uploading, setUploading] = useState(false);
  const [uploadProgress, setUploadProgress] = useState(0);
  const [uploadError, setUploadError] = useState(null);
  const [lastUploaded, setLastUploaded] = useState(null);

  useEffect(() => {
    let active = true;
    fetchSystemHealth()
      .then((data) => {
        if (active) setHealthStatus(data.status || 'UP');
      })
      .catch(() => {
        if (active) setHealthStatus('OFFLINE');
      });
    return () => {
      active = false;
    };
  }, []);

  const loadSummary = useCallback(async () => {
    const reqId = ++latestSummaryReqIdRef.current;
    setLoadingSummary(true);
    setSummaryError(null);
    try {
      const summaryRes = await getDashboardSummary();
      if (reqId !== latestSummaryReqIdRef.current) return;
      setSummary(summaryRes);
    } catch (err) {
      if (reqId !== latestSummaryReqIdRef.current) return;
      setSummaryError(err.response?.data?.message || 'Failed to load dashboard summary.');
    } finally {
      if (reqId === latestSummaryReqIdRef.current) {
        setLoadingSummary(false);
      }
    }
  }, []);

  const loadDatasetOptions = useCallback(async () => {
    const reqId = ++latestDatasetOptionsReqIdRef.current;
    setLoadingDatasetOptions(true);
    setDatasetOptionsError(null);
    try {
      const pageSize = 100;
      const firstPage = await listDatasets({ page: 0, size: pageSize, sort: 'created_desc' });
      if (reqId !== latestDatasetOptionsReqIdRef.current) return;
      const totalPages = firstPage?.totalPages ?? 1;
      const collected = [...(firstPage?.content || [])];
      for (let page = 1; page < totalPages; page += 1) {
        const nextPage = await listDatasets({ page, size: pageSize, sort: 'created_desc' });
        if (reqId !== latestDatasetOptionsReqIdRef.current) return;
        if (Array.isArray(nextPage?.content)) {
          collected.push(...nextPage.content);
        }
      }
      const seen = new Set();
      const readyOptions = collected.filter((ds) => {
        if (!ds || !ds.id || seen.has(ds.id)) return false;
        seen.add(ds.id);
        return ds.status !== 'PROCESSING' && ds.status !== 'FAILED';
      });
      setDatasetOptions(readyOptions);
    } catch (err) {
      if (reqId !== latestDatasetOptionsReqIdRef.current) return;
      setDatasetOptions([]);
      setDatasetOptionsError(err.response?.data?.message || 'Failed to load dataset filter options.');
    } finally {
      if (reqId === latestDatasetOptionsReqIdRef.current) {
        setLoadingDatasetOptions(false);
      }
    }
  }, []);

  const loadAnalyses = useCallback(async () => {
    const reqId = ++latestAnalysesReqIdRef.current;
    setLoadingAnalyses(true);
    setAnalysesError(null);
    try {
      const data = await listAnalyses({
        datasetId: analysesQuery.datasetId || undefined,
        type: analysesQuery.type || undefined,
        status: analysesQuery.status || undefined,
        page: analysesQuery.page,
        size: 5,
      });
      if (reqId !== latestAnalysesReqIdRef.current) return;
      setAnalyses(data?.content || []);
      setAnalysesTotalPages(data?.totalPages || 0);
    } catch (err) {
      if (reqId !== latestAnalysesReqIdRef.current) return;
      setAnalysesError(err.response?.data?.message || 'Failed to load analysis history.');
    } finally {
      if (reqId === latestAnalysesReqIdRef.current) {
        setLoadingAnalyses(false);
      }
    }
  }, [analysesQuery]);

  useEffect(() => {
    loadSummary();
  }, [loadSummary]);

  useEffect(() => {
    loadDatasetOptions();
  }, [loadDatasetOptions]);

  useEffect(() => {
    loadAnalyses();
  }, [loadAnalyses]);

  const handleQuickUpload = async (file) => {
    setUploading(true);
    setUploadProgress(0);
    setUploadError(null);
    setLastUploaded(null);
    try {
      const created = await uploadDataset(file, setUploadProgress);
      setLastUploaded(created);
      addToast({
        title: 'Dataset uploaded and profiled',
        message: `${created.originalFilename} (${created.rowCount ?? 0} rows, ${created.columnCount ?? 0} columns)`,
        variant: 'success',
      });
      setAnalysesQuery((prev) => ({
        ...prev,
        page: 0,
        refreshTick: prev.refreshTick + 1,
      }));
      await Promise.all([loadSummary(), loadDatasetOptions()]);
    } catch (err) {
      setUploadError(err.response?.data?.message || 'Failed to upload or validate CSV file.');
    } finally {
      setUploading(false);
      setUploadProgress(0);
    }
  };

  const severityChartData = useMemo(() => {
    const sb = summary?.insightSeverityBreakdown;
    if (!sb) return [];
    return [
      { name: 'CRITICAL', value: sb.critical || 0 },
      { name: 'WARNING', value: sb.warning || 0 },
      { name: 'INFO', value: sb.info || 0 },
    ].filter((d) => d.value > 0);
  }, [summary]);

  const analysesBreakdownEmpty = !summary || summary.totalAnalyses === 0;
  const severityChartEmpty = severityChartData.length === 0;

  const analysisColumns = [
    {
      key: 'startedAt',
      label: 'Started',
      render: (row) => (
        <span className="font-mono text-xs text-ink-muted">
          {row.startedAt ? new Date(row.startedAt).toLocaleString() : '—'}
        </span>
      ),
    },
    {
      key: 'datasetFilename',
      label: 'Dataset',
      render: (row) => (
        <Link to={`/datasets/${row.datasetId}`} className="font-medium text-accent hover:underline">
          {row.datasetFilename || row.datasetId}
        </Link>
      ),
    },
    {
      key: 'datasetVersion',
      label: 'Version',
      render: (row) => <span className="font-mono text-xs">v{row.datasetVersion ?? 0}</span>,
    },
    { key: 'type', label: 'Type' },
    { key: 'status', label: 'Status' },
  ];

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="text-page text-ink-primary">Overview</h2>
          <p className="text-sm text-ink-muted">
            Live workspace metrics, active-version insights, and recent analysis activity.
          </p>
        </div>
        {healthStatus && (
          <span className="rounded-pill border border-surface-border bg-surface px-3 py-1 text-xs text-ink-secondary">
            API Status: <strong className="font-mono">{healthStatus}</strong>
          </span>
        )}
      </div>

      {summaryError && <ErrorBanner message={summaryError} onRetry={loadSummary} />}

      <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard
          label="Total Datasets"
          value={summary ? summary.totalDatasets : 0}
          helperText="Ready CSV datasets"
          loading={loadingSummary}
        />
        <StatCard
          label="Total Records"
          value={summary ? Number(summary.totalRecords || 0).toLocaleString() : 0}
          helperText="Active-version rows across ready datasets"
          loading={loadingSummary}
        />
        <StatCard
          label="Completed Analyses"
          value={summary ? summary.totalAnalyses : 0}
          helperText={`${summary?.totalInsights ?? 0} active-version insights`}
          loading={loadingSummary}
        />
        <StatCard
          label="Generated Reports"
          value={summary ? summary.totalReports : 0}
          helperText="Exported PDF reports"
          loading={loadingSummary}
        />
      </div>

      <div className="grid gap-6 lg:grid-cols-2">
        <ChartCard
          title="Analyses by Type"
          subtitle="Completed runs recorded across all dataset versions"
          loading={loadingSummary}
          error={!summary ? summaryError : null}
          onRetry={loadSummary}
          isEmpty={analysesBreakdownEmpty}
          emptyTitle="No completed analyses yet"
          emptyDescription="Upload a CSV dataset to automatically run profiling and unlock EDA, cleaning, charts, and insights."
          exportFileName="dashboard-analyses-by-type.png"
        >
          <div className="h-64 w-full min-w-0">
            <ResponsiveContainer width="100%" height="100%">
              <BarChart data={summary?.analysisBreakdown || []} margin={{ top: 10, right: 16, left: 0, bottom: 10 }}>
                <CartesianGrid strokeDasharray="3 3" stroke="#243044" />
                <XAxis dataKey="type" tick={{ fill: '#94a3b8', fontSize: 11 }} />
                <YAxis allowDecimals={false} tick={{ fill: '#94a3b8', fontSize: 11 }} />
                <Tooltip />
                <Bar dataKey="count" fill="#3b82f6" radius={[4, 4, 0, 0]} />
              </BarChart>
            </ResponsiveContainer>
          </div>
        </ChartCard>

        <ChartCard
          title="Active Insights by Severity"
          subtitle="Counts from the latest completed Insights run per dataset's active version"
          loading={loadingSummary}
          error={!summary ? summaryError : null}
          onRetry={loadSummary}
          isEmpty={severityChartEmpty}
          emptyTitle="No active-version insights yet"
          emptyDescription="Open any dataset's Insights tab to generate deterministic findings for its active version."
          exportFileName="dashboard-insights-by-severity.png"
        >
          <div className="grid min-w-0 items-center gap-4 sm:grid-cols-2">
            <div className="h-56 w-full min-w-0">
              <ResponsiveContainer width="100%" height="100%">
                <PieChart>
                  <Pie
                    data={severityChartData}
                    dataKey="value"
                    nameKey="name"
                    cx="50%"
                    cy="50%"
                    innerRadius={45}
                    outerRadius={78}
                  >
                    {severityChartData.map((entry) => (
                      <Cell key={entry.name} fill={SEVERITY_COLORS[entry.name] || '#64748b'} />
                    ))}
                  </Pie>
                  <Tooltip />
                </PieChart>
              </ResponsiveContainer>
            </div>
            <div className="space-y-2 text-sm">
              <div className="flex items-center justify-between rounded-control border border-surface-border bg-surface-elevated px-3 py-2">
                <span className="font-medium text-status-danger">CRITICAL</span>
                <span className="font-mono text-ink-primary">{summary?.insightSeverityBreakdown?.critical ?? 0}</span>
              </div>
              <div className="flex items-center justify-between rounded-control border border-surface-border bg-surface-elevated px-3 py-2">
                <span className="font-medium text-status-warning">WARNING</span>
                <span className="font-mono text-ink-primary">{summary?.insightSeverityBreakdown?.warning ?? 0}</span>
              </div>
              <div className="flex items-center justify-between rounded-control border border-surface-border bg-surface-elevated px-3 py-2">
                <span className="font-medium text-status-info">INFO</span>
                <span className="font-mono text-ink-primary">{summary?.insightSeverityBreakdown?.info ?? 0}</span>
              </div>
            </div>
          </div>
        </ChartCard>
      </div>

      <div className="grid gap-6 lg:grid-cols-2">
        <section className="min-w-0 space-y-3 rounded-card border border-surface-border bg-surface p-5">
          <div>
            <h3 className="text-section text-ink-primary">Quick Upload</h3>
            <p className="mt-0.5 text-xs text-ink-muted">
              Upload a CSV directly from the dashboard to profile it and update live metrics.
            </p>
          </div>
          <UploadDropzone
            onFileSelected={handleQuickUpload}
            uploading={uploading}
            progress={uploadProgress}
          />
          {uploadError && <ErrorBanner message={uploadError} />}
          {lastUploaded && (
            <div className="flex flex-wrap items-center justify-between gap-2 rounded-control border border-status-info/40 bg-status-info/10 px-3 py-2 text-xs text-ink-primary">
              <span>
                Uploaded <strong>{lastUploaded.originalFilename}</strong> ({lastUploaded.rowCount ?? 0} rows)
              </span>
              <Link to={`/datasets/${lastUploaded.id}`} className="font-semibold text-accent hover:underline">
                Open Dataset →
              </Link>
            </div>
          )}
        </section>

        <section className="min-w-0 space-y-3 rounded-card border border-surface-border bg-surface p-5">
          <div className="flex items-center justify-between">
            <h3 className="text-section text-ink-primary">Recent Datasets</h3>
            <Link to="/datasets" className="text-xs font-medium text-accent hover:underline">
              View all →
            </Link>
          </div>
          {loadingSummary ? (
            <LoadingSkeleton rows={3} label="Loading recent datasets..." />
          ) : !summary?.recentDatasets?.length ? (
            <EmptyState
              title="No datasets uploaded yet"
              description="Use Quick Upload or go to Datasets to upload your first CSV."
            />
          ) : (
            <ul className="divide-y divide-surface-border">
              {summary.recentDatasets.map((ds) => (
                <li key={ds.id} className="flex flex-wrap items-center justify-between gap-2 py-2.5 text-sm">
                  <div>
                    <Link to={`/datasets/${ds.id}`} className="font-medium text-accent hover:underline">
                      {ds.originalFilename}
                    </Link>
                    <p className="text-xs text-ink-muted">
                      {ds.rowCount ?? 0} rows · {ds.columnCount ?? 0} cols · {formatBytes(ds.sizeBytes)}
                    </p>
                  </div>
                  <span className="rounded-pill border border-surface-border bg-surface-elevated px-2.5 py-0.5 font-mono text-xs text-ink-secondary">
                    v{ds.currentVersion ?? 0}
                  </span>
                </li>
              ))}
            </ul>
          )}
        </section>
      </div>

      <section className="space-y-4 rounded-card border border-surface-border bg-surface p-5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h3 className="text-section text-ink-primary">Recent Analyses &amp; Activity</h3>
            <p className="mt-0.5 text-xs text-ink-muted">
              Filter live execution history across datasets, analysis types, and statuses.
            </p>
          </div>

          <div className="flex flex-wrap gap-2">
            <select
              aria-label="Filter by dataset"
              value={analysesQuery.datasetId}
              disabled={loadingDatasetOptions || Boolean(datasetOptionsError)}
              onChange={(e) => {
                const value = e.target.value;
                setAnalysesQuery((prev) => ({ ...prev, datasetId: value, page: 0 }));
              }}
              className="rounded-control border border-surface-border bg-canvas px-3 py-1.5 text-xs text-ink-primary disabled:opacity-50"
            >
              <option value="">
                {datasetOptionsError
                  ? 'Dataset list unavailable'
                  : loadingDatasetOptions
                    ? 'Loading datasets...'
                    : 'All Datasets'}
              </option>
              {datasetOptions.map((ds) => (
                <option key={ds.id} value={ds.id}>
                  {ds.originalFilename}
                </option>
              ))}
            </select>

            <select
              aria-label="Filter by analysis type"
              value={analysesQuery.type}
              onChange={(e) => {
                const value = e.target.value;
                setAnalysesQuery((prev) => ({ ...prev, type: value, page: 0 }));
              }}
              className="rounded-control border border-surface-border bg-canvas px-3 py-1.5 text-xs text-ink-primary"
            >
              <option value="">All Types</option>
              {ANALYSIS_TYPES.map((t) => (
                <option key={t} value={t}>
                  {t}
                </option>
              ))}
            </select>

            <select
              aria-label="Filter by analysis status"
              value={analysesQuery.status}
              onChange={(e) => {
                const value = e.target.value;
                setAnalysesQuery((prev) => ({ ...prev, status: value, page: 0 }));
              }}
              className="rounded-control border border-surface-border bg-canvas px-3 py-1.5 text-xs text-ink-primary"
            >
              <option value="">All Statuses</option>
              {ANALYSIS_STATUSES.map((s) => (
                <option key={s} value={s}>
                  {s}
                </option>
              ))}
            </select>
          </div>
        </div>

        {datasetOptionsError && (
          <ErrorBanner
            title="Dataset filter unavailable"
            message={datasetOptionsError}
            onRetry={loadDatasetOptions}
          />
        )}

        <DataTable
          columns={analysisColumns}
          rows={analyses}
          loading={loadingAnalyses}
          error={analysesError}
          onRetry={loadAnalyses}
          page={analysesQuery.page}
          totalPages={analysesTotalPages}
          onPageChange={(nextPage) => setAnalysesQuery((prev) => ({ ...prev, page: nextPage }))}
          emptyTitle="No matching analyses"
          emptyDescription="Run profiling, cleaning, EDA, charts, or insights on a dataset to populate activity history."
        />
      </section>

      <section className="space-y-3 rounded-card border border-surface-border bg-surface p-5">
        <div>
          <h3 className="text-section text-ink-primary">Latest Active-Version Insights</h3>
          <p className="mt-0.5 text-xs text-ink-muted">
            Most recent findings from each ready dataset&apos;s current active version.
          </p>
        </div>
        {loadingSummary ? (
          <LoadingSkeleton rows={3} label="Loading recent findings..." />
        ) : !summary?.recentInsights?.length ? (
          <EmptyState
            title="No active-version insights yet"
            description="Generate insights inside any dataset to see priority findings summarized here."
          />
        ) : (
          <div className="divide-y divide-surface-border">
            {summary.recentInsights.map((item) => (
              <div key={item.id} className="flex flex-wrap items-start justify-between gap-3 py-3">
                <div className="space-y-1.5">
                  <div className="flex flex-wrap items-center gap-2">
                    <span
                      className={`rounded-pill border px-2 py-0.5 text-[11px] font-semibold ${
                        SEVERITY_BADGES[item.severity] || SEVERITY_BADGES.INFO
                      }`}
                    >
                      {item.severity}
                    </span>
                    <span className="text-sm font-medium text-ink-primary">{item.title}</span>
                  </div>
                  <div className="flex flex-wrap items-center gap-1.5">
                    {Array.isArray(item.columns) && item.columns.length > 0 ? (
                      item.columns.map((col) => (
                        <span
                          key={col}
                          className="rounded-pill border border-surface-border bg-surface-elevated px-2 py-0.5 font-mono text-[11px] text-ink-secondary"
                        >
                          {col}
                        </span>
                      ))
                    ) : (
                      <span className="rounded-pill border border-surface-border bg-surface-elevated px-2 py-0.5 text-[11px] text-ink-muted">
                        Dataset-wide (all columns)
                      </span>
                    )}
                  </div>
                  <p className="text-xs text-ink-muted">{item.suggestion}</p>
                </div>
                <Link
                  to={`/datasets/${item.datasetId}`}
                  className="text-xs font-medium text-accent hover:underline"
                >
                  {item.datasetFilename} (v{item.datasetVersion}) →
                </Link>
              </div>
            ))}
          </div>
        )}
      </section>
    </div>
  );
}
