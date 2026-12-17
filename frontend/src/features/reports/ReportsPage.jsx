import { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import {
  downloadReportPdf,
  extractApiErrorMessage,
  formatBytes,
  listReports,
} from '../../api/reportsApi';
import DataTable from '../../components/DataTable';
import ErrorBanner from '../../components/ErrorBanner';

export default function ReportsPage() {
  const [reports, setReports] = useState([]);
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [downloadError, setDownloadError] = useState(null);
  const [downloadingId, setDownloadingId] = useState(null);
  const reqIdRef = useRef(0);

  const loadReports = useCallback(async () => {
    const reqId = ++reqIdRef.current;
    setLoading(true);
    setError(null);
    try {
      const data = await listReports({ page, size: 10 });
      if (reqId !== reqIdRef.current) return;
      setReports(data.content || []);
      setTotalPages(data.totalPages || 0);
    } catch (err) {
      if (reqId !== reqIdRef.current) return;
      setError(err.response?.data?.message || 'Failed to load reports history.');
    } finally {
      if (reqId === reqIdRef.current) {
        setLoading(false);
      }
    }
  }, [page]);

  useEffect(() => {
    loadReports();
  }, [loadReports]);

  const handleDownload = async (row) => {
    setDownloadingId(row.id);
    setDownloadError(null);
    try {
      await downloadReportPdf(row.id, row.fileName);
    } catch (err) {
      const msg = await extractApiErrorMessage(err, 'Failed to download PDF report.');
      setDownloadError(msg);
    } finally {
      setDownloadingId(null);
    }
  };

  const columns = [
    { key: 'fileName', label: 'Report File' },
    {
      key: 'datasetName',
      label: 'Dataset',
      render: (row) => (
        <Link
          to={`/datasets/${row.datasetId}`}
          className="font-medium text-accent hover:underline"
        >
          {row.datasetName || row.datasetId}
        </Link>
      ),
    },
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
      label: 'Action',
      render: (row) => (
        <button
          type="button"
          onClick={() => handleDownload(row)}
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
      <div>
        <h2 className="text-page text-ink-primary">Reports History</h2>
        <p className="text-sm text-ink-muted">
          Re-download generated PDF reports and track which dataset version produced each report.
        </p>
      </div>

      {downloadError && <ErrorBanner message={downloadError} />}

      <DataTable
        columns={columns}
        rows={reports}
        loading={loading}
        error={error}
        onRetry={loadReports}
        page={page}
        totalPages={totalPages}
        onPageChange={setPage}
        emptyTitle="No reports generated yet"
        emptyDescription="Open a dataset's Reports tab to generate a PDF report or export a CSV/JSON summary."
      />
    </div>
  );
}
