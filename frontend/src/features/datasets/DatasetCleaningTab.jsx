import { useState } from 'react';
import { cleanDataset } from '../../api/datasetsApi';
import ColumnTypeBadge from '../../components/ColumnTypeBadge';
import ErrorBanner from '../../components/ErrorBanner';
import StatCard from '../../components/StatCard';
import { useToast } from '../../context/ToastContext';

const OP_LABELS = {
  remove_duplicates: 'Remove duplicate rows',
  trim_whitespace: 'Trim outer whitespace',
  drop_rows_missing_threshold: 'Drop rows above missing threshold (%)',
  drop_columns_missing_threshold: 'Drop columns above missing threshold (%)',
  fill_missing_numeric: 'Fill missing numeric values',
  fill_missing_categorical: 'Fill missing categorical values',
  convert_column_type: 'Convert column type',
};

export default function DatasetCleaningTab({ datasetId, activeVersion = 0, columns = [], onCleaned }) {
  const { addToast } = useToast();
  const [opType, setOpType] = useState('remove_duplicates');
  const [column, setColumn] = useState('');
  const [thresholdPercent, setThresholdPercent] = useState('50');
  const [numStrategy, setNumStrategy] = useState('median');
  const [catStrategy, setCatStrategy] = useState('mode');
  const [constantValue, setConstantValue] = useState('');
  const [targetType, setTargetType] = useState('NUMERIC');
  const [dateFormatPreference, setDateFormatPreference] = useState('AUTO_STRICT');
  const [queue, setQueue] = useState([]);

  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState(null);
  const [result, setResult] = useState(null);

  const selectedCol = column || columns[0]?.name || '';

  const buildOperation = () => {
    switch (opType) {
      case 'remove_duplicates':
        return { type: 'remove_duplicates' };
      case 'trim_whitespace':
        return { type: 'trim_whitespace' };
      case 'drop_rows_missing_threshold': {
        const pct = Number(thresholdPercent);
        if (!Number.isFinite(pct) || pct <= 0 || pct > 100) {
          setError('Threshold percent must be greater than 0 and at most 100.');
          return null;
        }
        return { type: 'drop_rows_missing_threshold', thresholdPercent: pct };
      }
      case 'drop_columns_missing_threshold': {
        const pct = Number(thresholdPercent);
        if (!Number.isFinite(pct) || pct <= 0 || pct > 100) {
          setError('Threshold percent must be greater than 0 and at most 100.');
          return null;
        }
        return { type: 'drop_columns_missing_threshold', thresholdPercent: pct };
      }
      case 'fill_missing_numeric': {
        if (!selectedCol) {
          setError('Select a target column first.');
          return null;
        }
        const op = { type: 'fill_missing_numeric', column: selectedCol, strategy: numStrategy };
        if (numStrategy === 'constant') {
          const val = Number(constantValue);
          if (constantValue.trim() === '' || !Number.isFinite(val)) {
            setError('Enter a valid finite number for constant fill.');
            return null;
          }
          op.constantValue = val;
        }
        return op;
      }
      case 'fill_missing_categorical': {
        if (!selectedCol) {
          setError('Select a target column first.');
          return null;
        }
        const op = { type: 'fill_missing_categorical', column: selectedCol, strategy: catStrategy };
        if (catStrategy === 'constant') {
          if (!constantValue.trim()) {
            setError('Enter a non-empty text value for constant categorical fill.');
            return null;
          }
          op.constantValue = constantValue.trim();
        }
        return op;
      }
      case 'convert_column_type': {
        if (!selectedCol) {
          setError('Select a target column first.');
          return null;
        }
        const op = { type: 'convert_column_type', column: selectedCol, targetType };
        if (targetType === 'DATETIME') {
          op.dateFormatPreference = dateFormatPreference;
        }
        return op;
      }
      default:
        return null;
    }
  };

  const handleAddStep = (e) => {
    e.preventDefault();
    setError(null);
    const op = buildOperation();
    if (!op) return;
    setQueue((prev) => [...prev, op]);
  };

  const moveStep = (idx, dir) => {
    const next = [...queue];
    const swapIdx = idx + dir;
    if (swapIdx < 0 || swapIdx >= next.length) return;
    [next[idx], next[swapIdx]] = [next[swapIdx], next[idx]];
    setQueue(next);
  };

  const describeStep = (op) => {
    switch (op.type) {
      case 'drop_rows_missing_threshold':
        return `Drop rows with >= ${op.thresholdPercent}% missing`;
      case 'drop_columns_missing_threshold':
        return `Drop columns with >= ${op.thresholdPercent}% missing`;
      case 'fill_missing_numeric':
        return `Fill numeric missing in "${op.column}" with ${op.strategy}${
          op.strategy === 'constant' ? ` (${op.constantValue})` : ''
        }`;
      case 'fill_missing_categorical':
        return `Fill categorical missing in "${op.column}" with ${op.strategy}${
          op.strategy === 'constant' ? ` ("${op.constantValue}")` : ''
        }`;
      case 'convert_column_type':
        return `Convert "${op.column}" to ${op.targetType}${
          op.targetType === 'DATETIME' ? ` [${op.dateFormatPreference}]` : ''
        }`;
      default:
        return OP_LABELS[op.type] || op.type;
    }
  };

  const handleApplyCleaning = async () => {
    if (queue.length === 0) {
      setError('Add at least one cleaning step before running.');
      return;
    }
    setSubmitting(true);
    setError(null);
    try {
      const res = await cleanDataset(datasetId, {
        sourceVersion: activeVersion,
        operations: queue,
      });
      setResult(res);
      setQueue([]);
      addToast({
        title: `Created cleaned version v${res.newVersion}`,
        message: `Original v${activeVersion} remains untouched; switched active version to v${res.newVersion}.`,
        variant: 'success',
      });
      await onCleaned?.(res);
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to execute cleaning pipeline.');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="space-y-6">
      <div className="rounded-card border border-surface-border bg-surface p-5">
        <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
          <div>
            <h3 className="text-card text-ink-primary">Data Cleaning Pipeline</h3>
            <p className="text-xs text-ink-muted">
              Original <span className="font-mono">v0</span> is never modified. Applying steps creates an immutable new version from{' '}
              <span className="font-mono">v{activeVersion}</span>.
            </p>
          </div>
          <span className="rounded-pill border border-surface-border bg-surface-elevated px-3 py-1 font-mono text-xs text-ink-secondary">
            Base: v{activeVersion}
          </span>
        </div>

        {error && <div className="mb-4"><ErrorBanner message={error} /></div>}

        <form onSubmit={handleAddStep} className="grid gap-3 md:grid-cols-4">
          <div>
            <label htmlFor="clean-op-type" className="mb-1 block text-xs text-ink-muted">
              Operation
            </label>
            <select
              id="clean-op-type"
              value={opType}
              onChange={(e) => setOpType(e.target.value)}
              className="w-full rounded-control border border-surface-border bg-canvas px-3 py-2 text-sm text-ink-primary"
            >
              {Object.entries(OP_LABELS).map(([val, lbl]) => (
                <option key={val} value={val}>
                  {lbl}
                </option>
              ))}
            </select>
          </div>

          {['fill_missing_numeric', 'fill_missing_categorical', 'convert_column_type'].includes(opType) && (
            <div>
              <label htmlFor="clean-col" className="mb-1 block text-xs text-ink-muted">
                Column
              </label>
              <select
                id="clean-col"
                value={selectedCol}
                onChange={(e) => setColumn(e.target.value)}
                disabled={columns.length === 0}
                className="w-full rounded-control border border-surface-border bg-canvas px-3 py-2 text-sm text-ink-primary"
              >
                {columns.map((c) => (
                  <option key={c.name} value={c.name}>
                    {c.name} ({c.detectedType})
                  </option>
                ))}
              </select>
            </div>
          )}

          {(opType === 'drop_rows_missing_threshold' || opType === 'drop_columns_missing_threshold') && (
            <div>
              <label htmlFor="clean-threshold" className="mb-1 block text-xs text-ink-muted">
                Missing Threshold (%)
              </label>
              <input
                id="clean-threshold"
                type="number"
                min="1"
                max="100"
                step="1"
                value={thresholdPercent}
                onChange={(e) => setThresholdPercent(e.target.value)}
                className="w-full rounded-control border border-surface-border bg-canvas px-3 py-2 text-sm text-ink-primary"
              />
            </div>
          )}

          {opType === 'fill_missing_numeric' && (
            <>
              <div>
                <label htmlFor="clean-num-strategy" className="mb-1 block text-xs text-ink-muted">
                  Strategy
                </label>
                <select
                  id="clean-num-strategy"
                  value={numStrategy}
                  onChange={(e) => setNumStrategy(e.target.value)}
                  className="w-full rounded-control border border-surface-border bg-canvas px-3 py-2 text-sm text-ink-primary"
                >
                  <option value="median">Median</option>
                  <option value="mean">Mean</option>
                  <option value="constant">Constant</option>
                </select>
              </div>
              {numStrategy === 'constant' && (
                <div>
                  <label htmlFor="clean-const-val" className="mb-1 block text-xs text-ink-muted">
                    Constant Value
                  </label>
                  <input
                    id="clean-const-val"
                    type="number"
                    step="any"
                    value={constantValue}
                    onChange={(e) => setConstantValue(e.target.value)}
                    placeholder="0"
                    className="w-full rounded-control border border-surface-border bg-canvas px-3 py-2 text-sm text-ink-primary"
                  />
                </div>
              )}
            </>
          )}

          {opType === 'fill_missing_categorical' && (
            <>
              <div>
                <label htmlFor="clean-cat-strategy" className="mb-1 block text-xs text-ink-muted">
                  Strategy
                </label>
                <select
                  id="clean-cat-strategy"
                  value={catStrategy}
                  onChange={(e) => setCatStrategy(e.target.value)}
                  className="w-full rounded-control border border-surface-border bg-canvas px-3 py-2 text-sm text-ink-primary"
                >
                  <option value="mode">Mode (Most frequent)</option>
                  <option value="constant">Constant text</option>
                </select>
              </div>
              {catStrategy === 'constant' && (
                <div>
                  <label htmlFor="clean-cat-const" className="mb-1 block text-xs text-ink-muted">
                    Replacement Text
                  </label>
                  <input
                    id="clean-cat-const"
                    type="text"
                    value={constantValue}
                    onChange={(e) => setConstantValue(e.target.value)}
                    placeholder="Unknown"
                    className="w-full rounded-control border border-surface-border bg-canvas px-3 py-2 text-sm text-ink-primary"
                  />
                </div>
              )}
            </>
          )}

          {opType === 'convert_column_type' && (
            <>
              <div>
                <label htmlFor="clean-target-type" className="mb-1 block text-xs text-ink-muted">
                  Target Type
                </label>
                <select
                  id="clean-target-type"
                  value={targetType}
                  onChange={(e) => setTargetType(e.target.value)}
                  className="w-full rounded-control border border-surface-border bg-canvas px-3 py-2 text-sm text-ink-primary"
                >
                  <option value="NUMERIC">NUMERIC</option>
                  <option value="DATETIME">DATETIME</option>
                  <option value="BOOLEAN">BOOLEAN</option>
                  <option value="CATEGORICAL">CATEGORICAL</option>
                  <option value="TEXT">TEXT</option>
                </select>
              </div>
              {targetType === 'DATETIME' && (
                <div>
                  <label htmlFor="clean-date-fmt" className="mb-1 block text-xs text-ink-muted">
                    Date Interpretation
                  </label>
                  <select
                    id="clean-date-fmt"
                    value={dateFormatPreference}
                    onChange={(e) => setDateFormatPreference(e.target.value)}
                    className="w-full rounded-control border border-surface-border bg-canvas px-3 py-2 text-sm text-ink-primary"
                  >
                    <option value="AUTO_STRICT">ISO / Named Months Only (Strict)</option>
                    <option value="DMY">Day-First (DD/MM/YYYY)</option>
                    <option value="MDY">Month-First (MM/DD/YYYY)</option>
                  </select>
                </div>
              )}
            </>
          )}

          <div className="flex items-end">
            <button
              type="submit"
              className="w-full rounded-control border border-accent bg-accent/15 px-4 py-2 text-sm font-medium text-accent hover:bg-accent/25"
            >
              + Add Step
            </button>
          </div>
        </form>

        <div className="mt-5 space-y-2">
          <div className="flex items-center justify-between">
            <span className="text-xs font-medium uppercase tracking-wider text-ink-muted">
              Queued Steps ({queue.length})
            </span>
            {queue.length > 0 && (
              <button
                type="button"
                onClick={() => setQueue([])}
                className="text-xs text-ink-muted hover:text-ink-primary"
              >
                Clear steps
              </button>
            )}
          </div>

          {queue.length === 0 ? (
            <p className="rounded-control border border-dashed border-surface-border p-3 text-xs text-ink-muted">
              No cleaning operations queued yet. Add steps above in the exact order you want them applied.
            </p>
          ) : (
            <ol className="space-y-2">
              {queue.map((op, idx) => (
                <li
                  key={`${op.type}-${idx}`}
                  className="flex flex-wrap items-center justify-between gap-2 rounded-control border border-surface-border bg-canvas px-3 py-2 text-sm"
                >
                  <span className="text-ink-primary">
                    <span className="mr-2 font-mono text-xs text-ink-muted">{idx + 1}.</span>
                    {describeStep(op)}
                  </span>
                  <div className="flex items-center gap-1.5 text-xs">
                    <button
                      type="button"
                      onClick={() => moveStep(idx, -1)}
                      disabled={idx === 0}
                      className="rounded border border-surface-border px-2 py-0.5 text-ink-secondary disabled:opacity-30"
                    >
                      Up
                    </button>
                    <button
                      type="button"
                      onClick={() => moveStep(idx, 1)}
                      disabled={idx === queue.length - 1}
                      className="rounded border border-surface-border px-2 py-0.5 text-ink-secondary disabled:opacity-30"
                    >
                      Down
                    </button>
                    <button
                      type="button"
                      onClick={() => setQueue((prev) => prev.filter((_, i) => i !== idx))}
                      className="rounded border border-status-danger/40 px-2 py-0.5 text-status-danger hover:bg-status-danger/10"
                    >
                      Remove
                    </button>
                  </div>
                </li>
              ))}
            </ol>
          )}

          <div className="pt-2">
            <button
              type="button"
              disabled={submitting || queue.length === 0}
              onClick={handleApplyCleaning}
              className="rounded-control bg-accent px-5 py-2 text-sm font-medium text-white hover:bg-accent-hover disabled:opacity-40"
            >
              {submitting ? 'Creating Cleaned Version...' : 'Create Cleaned Version'}
            </button>
          </div>
        </div>
      </div>

      {result && (
        <div className="space-y-4 rounded-card border border-surface-border bg-surface p-5">
          <div>
            <h4 className="text-card text-ink-primary">
              Before vs. After Summary (v{result.sourceVersion} → v{result.newVersion})
            </h4>
            <p className="text-xs text-ink-muted">
              Switch back to v{result.sourceVersion} at any time using the version selector at the top.
            </p>
          </div>

          <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
            <StatCard label="Rows" value={`${result.rowsBefore} → ${result.rowsAfter}`} />
            <StatCard label="Columns" value={`${result.columnsBefore} → ${result.columnsAfter}`} />
            <StatCard label="Missing Cells" value={`${result.missingCellsBefore} → ${result.missingCellsAfter}`} />
            <StatCard label="Duplicates" value={`${result.duplicateRowsBefore} → ${result.duplicateRowsAfter}`} />
          </div>

          {result.operationLogs?.length > 0 && (
            <div className="space-y-1.5">
              <h5 className="text-xs font-medium uppercase tracking-wider text-ink-muted">Operation Log</h5>
              <ul className="space-y-1 text-xs text-ink-secondary">
                {result.operationLogs.map((log, i) => (
                  <li key={i} className="rounded bg-canvas px-3 py-1.5">
                    {log.message}
                  </li>
                ))}
              </ul>
            </div>
          )}

          {result.columnChanges?.length > 0 && (
            <div className="overflow-x-auto">
              <table className="min-w-full text-left text-xs">
                <thead className="border-b border-surface-border text-ink-muted">
                  <tr>
                    <th className="py-2 pr-4">Column</th>
                    <th className="py-2 pr-4">Status</th>
                    <th className="py-2 pr-4">Type Before → After</th>
                    <th className="py-2 pr-4">Missing Before → After</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-surface-border/60">
                  {result.columnChanges.map((chg) => (
                    <tr key={chg.name}>
                      <td className="py-2 pr-4 font-medium text-ink-primary">{chg.name}</td>
                      <td className="py-2 pr-4 capitalize text-ink-secondary">{chg.status}</td>
                      <td className="py-2 pr-4">
                        <span className="inline-flex items-center gap-1.5">
                          <ColumnTypeBadge type={chg.typeBefore} />
                          <span>→</span>
                          {chg.typeAfter ? <ColumnTypeBadge type={chg.typeAfter} /> : <span className="text-status-danger">Dropped</span>}
                        </span>
                      </td>
                      <td className="py-2 pr-4 font-mono text-ink-secondary">
                        {chg.missingBefore} → {chg.missingAfter ?? '—'}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>
      )}
    </div>
  );
}
