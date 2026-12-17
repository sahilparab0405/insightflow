import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import ChartCard from './ChartCard';
import ColumnTypeBadge from './ColumnTypeBadge';
import ConfirmDialog from './ConfirmDialog';
import CorrelationHeatmap from './CorrelationHeatmap';
import DataTable from './DataTable';
import FilterBar from './FilterBar';
import InsightCard from './InsightCard';
import StatCard from './StatCard';
import UploadDropzone from './UploadDropzone';
import { resolveChartExportBackground } from '../utils/chartExport';

describe('Reusable UI Components', () => {
  it('renders StatCard loading and value states', () => {
    const { rerender } = render(<StatCard label="Total Datasets" loading />);
    expect(screen.queryByText('42')).not.toBeInTheDocument();

    rerender(<StatCard label="Total Datasets" value="—" helperText="No data yet" />);
    expect(screen.getByText('Total Datasets')).toBeInTheDocument();
    expect(screen.getByText('—')).toBeInTheDocument();
  });

  it('renders DataTable loading, error, empty, and paged rows', () => {
    const onRetry = vi.fn();
    const onPageChange = vi.fn();
    const cols = [{ key: 'name', label: 'Name' }];

    const { rerender } = render(<DataTable columns={cols} loading />);
    expect(screen.getByRole('status')).toBeInTheDocument();

    rerender(<DataTable columns={cols} error="Failed to load" onRetry={onRetry} />);
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(onRetry).toHaveBeenCalledTimes(1);

    rerender(<DataTable columns={cols} rows={[]} emptyTitle="Nothing here" />);
    expect(screen.getByText('Nothing here')).toBeInTheDocument();

    rerender(
      <DataTable
        columns={cols}
        rows={[{ id: 1, name: 'sales.csv' }]}
        page={0}
        totalPages={2}
        onPageChange={onPageChange}
      />
    );
    expect(screen.getByText('sales.csv')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Next' }));
    expect(onPageChange).toHaveBeenCalledWith(1);
  });

  it('validates file extension in UploadDropzone', () => {
    const onFileSelected = vi.fn();
    const { container } = render(<UploadDropzone onFileSelected={onFileSelected} />);
    const input = container.querySelector('input[type="file"]');

    const badFile = new File(['abc'], 'notes.txt', { type: 'text/plain' });
    fireEvent.change(input, { target: { files: [badFile] } });
    expect(screen.getByRole('alert')).toHaveTextContent('Only .csv files are supported.');
    expect(onFileSelected).not.toHaveBeenCalled();

    const goodFile = new File(['a,b\n1,2'], 'sample.csv', { type: 'text/csv' });
    fireEvent.change(input, { target: { files: [goodFile] } });
    expect(onFileSelected).toHaveBeenCalledWith(goodFile);
  });

  it('adds and removes filters in FilterBar', () => {
    const onAddFilter = vi.fn();
    const onRemoveFilter = vi.fn();
    render(
      <FilterBar
        columns={[{ name: 'region' }]}
        filters={[{ column: 'region', operator: 'equals', value: 'West' }]}
        onAddFilter={onAddFilter}
        onRemoveFilter={onRemoveFilter}
      />
    );

    fireEvent.change(screen.getByLabelText('Value'), { target: { value: 'East' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add Filter' }));
    expect(onAddFilter).toHaveBeenCalledWith({
      column: 'region',
      operator: 'equals',
      value: 'East',
    });

    fireEvent.click(screen.getByRole('button', { name: 'Remove filter region' }));
    expect(onRemoveFilter).toHaveBeenCalledWith(0);
  });

  it('renders InsightCard, ColumnTypeBadge, CorrelationHeatmap, and ConfirmDialog', () => {
    const onConfirm = vi.fn();
    const onCancel = vi.fn();

    render(
      <>
        <ColumnTypeBadge type="numeric" />
        <CorrelationHeatmap
          columns={['a', 'b']}
          matrix={[
            [1, 0.85],
            [0.85, 1],
          ]}
        />
        <InsightCard
          insight={{
            severity: 'WARNING',
            title: 'High missing values',
            description: 'Column age has missing entries.',
            columns: ['age'],
            evidence: { missingPct: '12.5%' },
            suggestion: 'Impute with median.',
          }}
        />
        <ConfirmDialog
          open
          title="Delete dataset?"
          message="This removes all versions."
          destructive
          onConfirm={onConfirm}
          onCancel={onCancel}
        />
      </>
    );

    expect(screen.getByText('NUMERIC')).toBeInTheDocument();
    expect(screen.getAllByText('0.85')).toHaveLength(2);
    expect(screen.getByText('High missing values')).toBeInTheDocument();
    expect(screen.getByText('WARNING')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Confirm' }));
    expect(onConfirm).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole('button', { name: 'Cancel' }));
    expect(onCancel).toHaveBeenCalledTimes(1);
  });

  it('resolves chart PNG export background for light and dark themes', () => {
    const hadDark = document.documentElement.classList.contains('dark');
    try {
      document.documentElement.classList.remove('dark');
      expect(resolveChartExportBackground()).toBe('#ffffff');

      document.documentElement.classList.add('dark');
      expect(resolveChartExportBackground()).toBe('#111827');
    } finally {
      if (hadDark) {
        document.documentElement.classList.add('dark');
      } else {
        document.documentElement.classList.remove('dark');
      }
    }
  });

  it('supports Escape close on ConfirmDialog, accessible ChartCard role, and async FilterBar columns', () => {
    const onCancel = vi.fn();
    render(
      <ConfirmDialog
        open
        title="Confirm Action"
        message="Proceed?"
        onConfirm={vi.fn()}
        onCancel={onCancel}
      />
    );
    expect(screen.getByRole('button', { name: 'Cancel' })).toHaveFocus();
    fireEvent.keyDown(window, { key: 'Escape' });
    expect(onCancel).toHaveBeenCalledTimes(1);

    render(
      <ChartCard title="Sales Trend">
        <div>svg-placeholder</div>
      </ChartCard>
    );
    expect(screen.getByRole('img', { name: 'Sales Trend' })).toBeInTheDocument();

    const onAddFilter = vi.fn();
    const { rerender } = render(<FilterBar columns={[]} onAddFilter={onAddFilter} />);
    expect(screen.getByLabelText('Column')).toBeDisabled();

    rerender(
      <FilterBar
        columns={[{ name: 'region' }, { name: 'revenue' }]}
        onAddFilter={onAddFilter}
      />
    );
    fireEvent.change(screen.getByLabelText('Value'), { target: { value: 'West' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add Filter' }));
    expect(onAddFilter).toHaveBeenCalledWith({
      column: 'region',
      operator: 'equals',
      value: 'West',
    });
  });
});
