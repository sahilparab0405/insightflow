import { useRef, useState } from 'react';
import { validateCsvSelection } from '../utils/validation';

export default function UploadDropzone({
  onFileSelected,
  uploading = false,
  progress = 0,
  disabled = false,
  maxSizeMb = 25,
}) {
  const inputRef = useRef(null);
  const [dragging, setDragging] = useState(false);
  const [localError, setLocalError] = useState(null);

  const handleFile = (file) => {
    const error = validateCsvSelection(file, maxSizeMb);
    if (error) {
      setLocalError(error);
      return;
    }
    setLocalError(null);
    if (onFileSelected) {
      onFileSelected(file);
    }
  };

  return (
    <div className="space-y-3">
      <div
        role="button"
        tabIndex={disabled ? -1 : 0}
        aria-label="Upload CSV dataset"
        onClick={() => !disabled && !uploading && inputRef.current?.click()}
        onKeyDown={(e) => {
          if ((e.key === 'Enter' || e.key === ' ') && !disabled && !uploading) {
            e.preventDefault();
            inputRef.current?.click();
          }
        }}
        onDragOver={(e) => {
          e.preventDefault();
          if (!disabled) setDragging(true);
        }}
        onDragLeave={() => setDragging(false)}
        onDrop={(e) => {
          e.preventDefault();
          setDragging(false);
          if (disabled || uploading) return;
          handleFile(e.dataTransfer.files?.[0]);
        }}
        className={`flex cursor-pointer flex-col items-center justify-center rounded-card border-2 border-dashed p-8 text-center transition-colors ${
          dragging
            ? 'border-accent bg-accent-soft'
            : 'border-surface-border bg-surface hover:border-accent/60'
        } ${disabled ? 'cursor-not-allowed opacity-60' : ''}`}
      >
        <input
          ref={inputRef}
          type="file"
          accept=".csv,text/csv"
          className="hidden"
          onChange={(e) => {
            const selected = e.target.files?.[0];
            e.target.value = '';
            handleFile(selected);
          }}
          disabled={disabled || uploading}
        />
        <p className="text-card text-ink-primary">
          {uploading ? 'Uploading dataset...' : 'Drop a CSV file here, or click to browse'}
        </p>
        <p className="mt-1 text-xs text-ink-muted">
          Supports .csv files up to {maxSizeMb} MB, 100,000 rows, and 100 columns.
        </p>
      </div>

      {uploading && (
        <div className="space-y-1">
          <div className="h-2 w-full overflow-hidden rounded-pill bg-surface-elevated">
            <div
              className="h-full bg-accent transition-all"
              style={{ width: `${Math.min(100, Math.max(0, progress))}%` }}
            />
          </div>
          <p className="text-right text-xs text-ink-muted">{progress}%</p>
        </div>
      )}

      {localError && (
        <p role="alert" className="text-xs text-status-danger">
          {localError}
        </p>
      )}
    </div>
  );
}
