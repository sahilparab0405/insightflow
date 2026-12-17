import { useState } from 'react';

const OPERATORS = [
  { value: 'equals', label: 'Equals' },
  { value: 'not_equals', label: 'Not equals' },
  { value: 'greater', label: 'Greater than' },
  { value: 'less', label: 'Less than' },
  { value: 'between', label: 'Between' },
  { value: 'in_list', label: 'In list (comma-separated)' },
  { value: 'contains', label: 'Contains' },
  { value: 'date_range', label: 'Date range' },
];

export default function FilterBar({ columns = [], filters = [], onAddFilter, onRemoveFilter, onClear }) {
  const [column, setColumn] = useState(columns[0]?.name || '');
  const [operator, setOperator] = useState('equals');
  const [value, setValue] = useState('');

  const effectiveColumn = columns.some((c) => c.name === column) ? column : columns[0]?.name || '';

  const handleSubmit = (e) => {
    e.preventDefault();
    if (!effectiveColumn || !value.trim()) return;
    onAddFilter?.({ column: effectiveColumn, operator, value: value.trim() });
    setValue('');
  };

  return (
    <div className="space-y-3 rounded-card border border-surface-border bg-surface p-4">
      <form onSubmit={handleSubmit} className="grid gap-3 sm:grid-cols-4">
        <div>
          <label htmlFor="filter-col" className="mb-1 block text-xs text-ink-muted">
            Column
          </label>
          <select
            id="filter-col"
            value={effectiveColumn}
            onChange={(e) => setColumn(e.target.value)}
            disabled={columns.length === 0}
            className="w-full rounded-control border border-surface-border bg-canvas px-3 py-2 text-sm text-ink-primary disabled:opacity-50"
          >
            {columns.length === 0 ? (
              <option value="">No columns loaded</option>
            ) : (
              columns.map((c) => (
                <option key={c.name} value={c.name}>
                  {c.name}
                </option>
              ))
            )}
          </select>
        </div>

        <div>
          <label htmlFor="filter-op" className="mb-1 block text-xs text-ink-muted">
            Operator
          </label>
          <select
            id="filter-op"
            value={operator}
            onChange={(e) => setOperator(e.target.value)}
            className="w-full rounded-control border border-surface-border bg-canvas px-3 py-2 text-sm text-ink-primary"
          >
            {OPERATORS.map((op) => (
              <option key={op.value} value={op.value}>
                {op.label}
              </option>
            ))}
          </select>
        </div>

        <div>
          <label htmlFor="filter-val" className="mb-1 block text-xs text-ink-muted">
            Value
          </label>
          <input
            id="filter-val"
            type="text"
            value={value}
            onChange={(e) => setValue(e.target.value)}
            placeholder={operator === 'between' ? 'min,max' : 'Enter filter value'}
            className="w-full rounded-control border border-surface-border bg-canvas px-3 py-2 text-sm text-ink-primary"
          />
        </div>

        <div className="flex items-end gap-2">
          <button
            type="submit"
            disabled={columns.length === 0 || !value.trim()}
            className="w-full rounded-control bg-accent px-4 py-2 text-sm font-medium text-white hover:bg-accent-hover disabled:opacity-40"
          >
            Add Filter
          </button>
        </div>
      </form>

      {filters.length > 0 && (
        <div className="flex flex-wrap items-center gap-2 pt-1">
          {filters.map((f, idx) => (
            <span
              key={`${f.column}-${f.operator}-${idx}`}
              className="inline-flex items-center gap-1.5 rounded-pill border border-surface-border bg-surface-elevated px-3 py-1 text-xs text-ink-secondary"
            >
              <span>
                {f.column} {f.operator} {f.value}
              </span>
              <button
                type="button"
                aria-label={`Remove filter ${f.column}`}
                onClick={() => onRemoveFilter?.(idx)}
                className="text-ink-muted hover:text-ink-primary"
              >
                ✕
              </button>
            </span>
          ))}
          {onClear && (
            <button type="button" onClick={onClear} className="text-xs text-accent hover:underline">
              Clear all
            </button>
          )}
        </div>
      )}
    </div>
  );
}
