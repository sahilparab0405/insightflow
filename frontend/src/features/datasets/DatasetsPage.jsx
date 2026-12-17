import { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { deleteDataset, listDatasets, uploadDataset } from '../../api/datasetsApi';
import ConfirmDialog from '../../components/ConfirmDialog';
import DataTable from '../../components/DataTable';
import ErrorBanner from '../../components/ErrorBanner';
import UploadDropzone from '../../components/UploadDropzone';
import { useToast } from '../../context/ToastContext';

function formatBytes(bytes) {
  if (bytes == null) return '—';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

export default function DatasetsPage() {
  const navigate = useNavigate();
  const { addToast } = useToast();

  const [datasets, setDatasets] = useState([]);
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(0);
  const [search, setSearch] = useState('');
  const [sortBy, setSortBy] = useState('created_desc');

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const [uploading, setUploading] = useState(false);
  const [uploadProgress, setUploadProgress] = useState(0);
  const [uploadError, setUploadError] = useState(null);

  const [deleteTarget, setDeleteTarget] = useState(null);

  const loadDatasets = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await listDatasets({ page, size: 10, search, sort: sortBy });
      setDatasets(data.content || []);
      setTotalPages(data.totalPages || 0);
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load datasets.');
    } finally {
      setLoading(false);
    }
  }, [page, search, sortBy]);

  useEffect(() => {
    loadDatasets();
  }, [loadDatasets]);

  const handleFileSelected = async (file) => {
    setUploading(true);
    setUploadProgress(0);
    setUploadError(null);
    try {
      const created = await uploadDataset(file, setUploadProgress);
      addToast({
        title: 'Dataset uploaded and profiled',
        message: `${created.originalFilename} (${created.rowCount ?? 0} rows, ${created.columnCount ?? 0} columns)`,
        variant: 'success',
      });
      navigate(`/datasets/${created.id}`);
    } catch (err) {
      const message =
        err.response?.data?.message || 'Failed to upload or validate CSV file.';
      setUploadError(message);
    } finally {
      setUploading(false);
      setUploadProgress(0);
    }
  };

  const handleConfirmDelete = async () => {
    if (!deleteTarget) return;
    const target = deleteTarget;
    setDeleteTarget(null);
    try {
      await deleteDataset(target.id);
      addToast({
        title: 'Dataset deleted',
        message: `${target.originalFilename} and its stored files were removed.`,
        variant: 'info',
      });
      if (datasets.length === 1 && page > 0) {
        setPage((prev) => prev - 1);
      } else {
        await loadDatasets();
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to delete dataset.');
    }
  };

  const columns = [
    {
      key: 'originalFilename',
      label: 'Dataset',
      render: (row) => (
        <Link to={`/datasets/${row.id}`} className="font-medium text-accent hover:underline">
          {row.originalFilename}
        </Link>
      ),
    },
    { key: 'rowCount', label: 'Rows' },
    { key: 'columnCount', label: 'Columns' },
    {
      key: 'sizeBytes',
      label: 'Size',
      render: (row) => formatBytes(row.sizeBytes),
    },
    {
      key: 'currentVersion',
      label: 'Version',
      render: (row) => `v${row.currentVersion ?? 0}`,
    },
    { key: 'status', label: 'Status' },
    {
      key: 'actions',
      label: 'Actions',
      render: (row) => (
        <div className="flex items-center gap-3">
          <Link to={`/datasets/${row.id}`} className="text-xs font-medium text-accent hover:underline">
            Open
          </Link>
          <button
            type="button"
            onClick={() => setDeleteTarget(row)}
            className="text-xs font-medium text-status-danger hover:underline"
          >
            Delete
          </button>
        </div>
      ),
    },
  ];

  return (
    <div className="space-y-6">
      <div>
        <h2 className="text-page text-ink-primary">Datasets</h2>
        <p className="text-sm text-ink-muted">
          Upload CSV datasets, inspect quality profiles, and preview rows.
        </p>
      </div>

      <UploadDropzone
        onFileSelected={handleFileSelected}
        uploading={uploading}
        progress={uploadProgress}
      />

      {uploadError && (
        <ErrorBanner title="Upload failed" message={uploadError} />
      )}

      <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <input
          type="search"
          aria-label="Search datasets"
          value={search}
          onChange={(e) => {
            setPage(0);
            setSearch(e.target.value);
          }}
          placeholder="Search datasets by filename..."
          className="w-full rounded-control border border-surface-border bg-surface px-3.5 py-2 text-sm text-ink-primary placeholder:text-ink-muted sm:max-w-xs"
        />

        <select
          aria-label="Sort datasets"
          value={sortBy}
          onChange={(e) => {
            setPage(0);
            setSortBy(e.target.value);
          }}
          className="rounded-control border border-surface-border bg-surface px-3.5 py-2 text-sm text-ink-primary"
        >
          <option value="created_desc">Newest first</option>
          <option value="created_asc">Oldest first</option>
          <option value="name_asc">Name (A–Z)</option>
          <option value="name_desc">Name (Z–A)</option>
          <option value="rows_desc">Most rows</option>
          <option value="rows_asc">Fewest rows</option>
        </select>
      </div>

      <DataTable
        columns={columns}
        rows={datasets}
        loading={loading}
        error={error}
        onRetry={loadDatasets}
        page={page}
        totalPages={totalPages}
        onPageChange={setPage}
        emptyTitle="No datasets uploaded yet"
        emptyDescription="Drop a CSV file above to validate, profile, and preview your first dataset."
      />

      <ConfirmDialog
        open={Boolean(deleteTarget)}
        title="Delete dataset?"
        message={`This permanently removes "${deleteTarget?.originalFilename || ''}", its stored CSV files, and all associated analyses.`}
        confirmLabel="Delete Dataset"
        destructive
        onConfirm={handleConfirmDelete}
        onCancel={() => setDeleteTarget(null)}
      />
    </div>
  );
}
