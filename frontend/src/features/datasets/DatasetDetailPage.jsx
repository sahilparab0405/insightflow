import { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import {
  deleteDataset,
  getDataset,
  getDatasetPreview,
  getDatasetProfile,
  switchDatasetVersion,
} from '../../api/datasetsApi';
import ColumnTypeBadge from '../../components/ColumnTypeBadge';
import ConfirmDialog from '../../components/ConfirmDialog';
import DataTable from '../../components/DataTable';
import ErrorBanner from '../../components/ErrorBanner';
import LoadingSkeleton from '../../components/LoadingSkeleton';
import StatCard from '../../components/StatCard';
import { useToast } from '../../context/ToastContext';
import DatasetCleaningTab from './DatasetCleaningTab';
import DatasetEdaTab from './DatasetEdaTab';
import DatasetInsightsTab from './DatasetInsightsTab';
import DatasetReportsTab from './DatasetReportsTab';

const TABS = ['Preview', 'Profile', 'Cleaning', 'EDA', 'Insights', 'Reports'];

export default function DatasetDetailPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const { addToast } = useToast();

  const [activeTab, setActiveTab] = useState('Preview');
  const [dataset, setDataset] = useState(null);
  const [profile, setProfile] = useState(null);
  const [loadingMeta, setLoadingMeta] = useState(true);
  const [switchingVersion, setSwitchingVersion] = useState(false);
  const [metaError, setMetaError] = useState(null);

  const [preview, setPreview] = useState(null);
  const [previewPage, setPreviewPage] = useState(0);
  const [loadingPreview, setLoadingPreview] = useState(true);
  const [previewError, setPreviewError] = useState(null);

  const [filters, setFilters] = useState([]);
  const [confirmDelete, setConfirmDelete] = useState(false);

  const activeVersion = dataset?.currentVersion ?? 0;

  const loadMetadata = useCallback(
    async (explicitVersion) => {
      setLoadingMeta(true);
      setMetaError(null);
      try {
        const [dsData, profData] = await Promise.all([
          getDataset(id, explicitVersion),
          getDatasetProfile(id, explicitVersion),
        ]);
        setDataset(dsData);
        setProfile(profData);
      } catch (err) {
        setMetaError(err.response?.data?.message || 'Failed to load dataset metadata.');
      } finally {
        setLoadingMeta(false);
      }
    },
    [id]
  );

  const loadPreview = useCallback(async () => {
    if (!dataset) return;
    setLoadingPreview(true);
    setPreviewError(null);
    try {
      const data = await getDatasetPreview(id, {
        version: dataset.currentVersion,
        page: previewPage,
        size: 25,
      });
      setPreview(data);
    } catch (err) {
      setPreviewError(err.response?.data?.message || 'Failed to load CSV preview rows.');
    } finally {
      setLoadingPreview(false);
    }
  }, [id, dataset, previewPage]);

  useEffect(() => {
    loadMetadata();
  }, [loadMetadata]);

  useEffect(() => {
    loadPreview();
  }, [loadPreview]);

  const handleVersionChange = async (nextVersion) => {
    setSwitchingVersion(true);
    setMetaError(null);
    try {
      await switchDatasetVersion(id, nextVersion);
      setPreviewPage(0);
      await loadMetadata(nextVersion);
      addToast({
        title: `Switched to v${nextVersion}`,
        message: nextVersion === 0 ? 'Viewing immutable original upload.' : `Viewing cleaned version v${nextVersion}.`,
        variant: 'info',
      });
    } catch (err) {
      setMetaError(err.response?.data?.message || 'Failed to switch dataset version.');
    } finally {
      setSwitchingVersion(false);
    }
  };

  const handleDelete = async () => {
    setConfirmDelete(false);
    try {
      await deleteDataset(id);
      addToast({
        title: 'Dataset deleted',
        message: 'The dataset and its stored files have been removed.',
        variant: 'info',
      });
      navigate('/datasets', { replace: true });
    } catch (err) {
      setMetaError(err.response?.data?.message || 'Failed to delete dataset.');
    }
  };

  if (loadingMeta) {
    return <LoadingSkeleton rows={5} label="Loading dataset workspace..." />;
  }

  if (metaError) {
    return (
      <div className="space-y-4">
        <ErrorBanner message={metaError} onRetry={() => loadMetadata()} />
        <Link to="/datasets" className="inline-block text-sm text-accent hover:underline">
          ← Back to Datasets
        </Link>
      </div>
    );
  }

  const versionsList =
    dataset?.versions && dataset.versions.length > 0
      ? dataset.versions
      : [{ versionNumber: activeVersion, parentVersion: null }];

  const previewColumns = (preview?.columns || []).map((colName) => ({
    key: colName,
    label: colName,
  }));

  const profileColumns = [
    { key: 'name', label: 'Column' },
    {
      key: 'detectedType',
      label: 'Detected Type',
      render: (row) => <ColumnTypeBadge type={row.detectedType} />,
    },
    { key: 'missingCount', label: 'Missing Values' },
    { key: 'uniqueCount', label: 'Unique Values' },
    {
      key: 'isIdLike',
      label: 'ID-Like',
      render: (row) => (row.isIdLike ? 'Yes (>95% unique)' : 'No'),
    },
  ];

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <div className="flex flex-wrap items-center gap-3">
            <h2 className="text-page text-ink-primary">
              {dataset?.originalFilename || 'Dataset Workspace'}
            </h2>
            <div className="flex items-center gap-2">
              <label htmlFor="dataset-version-select" className="sr-only">
                Active dataset version
              </label>
              <select
                id="dataset-version-select"
                aria-label="Dataset version"
                value={activeVersion}
                disabled={switchingVersion}
                onChange={(e) => handleVersionChange(Number(e.target.value))}
                className="rounded-pill border border-surface-border bg-surface px-3 py-1 font-mono text-xs text-ink-secondary"
              >
                {versionsList.map((v) => (
                  <option key={v.versionNumber} value={v.versionNumber}>
                    {v.versionNumber === 0
                      ? 'v0 (Original)'
                      : `v${v.versionNumber} (Cleaned from v${v.parentVersion ?? 0})`}
                  </option>
                ))}
              </select>
            </div>
          </div>
          <p className="mt-1 font-mono text-xs text-ink-muted">ID: {id}</p>
        </div>

        <div className="flex items-center gap-3">
          <Link
            to="/datasets"
            className="rounded-control border border-surface-border px-3 py-1.5 text-sm text-ink-secondary hover:bg-surface-elevated"
          >
            Back
          </Link>
          <button
            type="button"
            onClick={() => setConfirmDelete(true)}
            className="rounded-control border border-status-danger/40 px-3 py-1.5 text-sm font-medium text-status-danger hover:bg-status-danger/10"
          >
            Delete
          </button>
        </div>
      </div>

      <div
        role="tablist"
        aria-label="Dataset analysis sections"
        className="flex flex-wrap gap-2 border-b border-surface-border pb-3"
      >
        {TABS.map((tab) => (
          <button
            key={tab}
            type="button"
            role="tab"
            aria-selected={activeTab === tab}
            onClick={() => setActiveTab(tab)}
            className={`rounded-control px-3.5 py-1.5 text-sm font-medium transition-colors ${
              activeTab === tab
                ? 'bg-accent text-white'
                : 'text-ink-secondary hover:bg-surface-elevated hover:text-ink-primary'
            }`}
          >
            {tab}
          </button>
        ))}
      </div>

      {activeTab === 'Preview' && (
        <DataTable
          columns={previewColumns}
          rows={preview?.rows || []}
          loading={loadingPreview}
          error={previewError}
          onRetry={loadPreview}
          page={previewPage}
          totalPages={preview?.totalPages || 0}
          onPageChange={setPreviewPage}
          emptyTitle="No preview rows available"
          emptyDescription="This dataset version has no rows to preview."
        />
      )}

      {activeTab === 'Profile' && (
        <div className="space-y-6">
          <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
            <StatCard label="Rows" value={profile?.rowCount} />
            <StatCard label="Columns" value={profile?.columnCount} />
            <StatCard label="Duplicate Rows" value={profile?.duplicateCount} />
            <StatCard
              label="Encoding / Delimiter"
              value={profile ? `${profile.encoding} (${profile.delimiter === '\t' ? 'TAB' : profile.delimiter})` : '—'}
            />
          </div>

          <DataTable
            columns={profileColumns}
            rows={profile?.columns || []}
            emptyTitle="No column metadata"
            emptyDescription="Column profiling metadata is not available."
          />
        </div>
      )}

      {activeTab === 'Cleaning' && (
        <DatasetCleaningTab
          datasetId={id}
          activeVersion={activeVersion}
          columns={profile?.columns || []}
          onCleaned={async (cleanRes) => {
            setPreviewPage(0);
            await loadMetadata(cleanRes.newVersion);
          }}
        />
      )}

      {activeTab === 'EDA' && (
        <DatasetEdaTab
          datasetId={id}
          activeVersion={activeVersion}
          columns={profile?.columns || []}
          filters={filters}
          onFiltersChange={setFilters}
        />
      )}

      {activeTab === 'Insights' && (
        <DatasetInsightsTab
          datasetId={id}
          activeVersion={activeVersion}
          columns={profile?.columns || []}
          filters={filters}
          onFiltersChange={setFilters}
        />
      )}

      {activeTab === 'Reports' && (
        <DatasetReportsTab
          datasetId={id}
          activeVersion={activeVersion}
          columns={profile?.columns || []}
          filters={filters}
          onFiltersChange={setFilters}
        />
      )}

      <ConfirmDialog
        open={confirmDelete}
        title="Delete dataset?"
        message={`This permanently removes "${dataset?.originalFilename || ''}", its stored CSV files, and all associated analyses.`}
        confirmLabel="Delete Dataset"
        destructive
        onConfirm={handleDelete}
        onCancel={() => setConfirmDelete(false)}
      />
    </div>
  );
}
