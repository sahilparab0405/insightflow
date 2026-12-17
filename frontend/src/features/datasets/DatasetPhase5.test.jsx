import { useState } from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import * as datasetsApi from '../../api/datasetsApi';
import { ToastProvider } from '../../context/ToastContext';
import DatasetCleaningTab from './DatasetCleaningTab';
import DatasetDetailPage from './DatasetDetailPage';
import DatasetEdaTab from './DatasetEdaTab';

describe('Phase 5 Dataset Cleaning, Versioning & EDA UI', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it('DatasetCleaningTab builds ordered operations with datetime preference and renders before/after summary', async () => {
    const cleanSpy = vi.spyOn(datasetsApi, 'cleanDataset').mockResolvedValue({
      sourceVersion: 0,
      newVersion: 1,
      rowsBefore: 4,
      rowsAfter: 3,
      columnsBefore: 2,
      columnsAfter: 2,
      missingCellsBefore: 1,
      missingCellsAfter: 0,
      duplicateRowsBefore: 1,
      duplicateRowsAfter: 0,
      operationLogs: [{ operationType: 'remove_duplicates', message: 'Removed 1 duplicate row(s).' }],
      columnChanges: [
        {
          name: 'order_date',
          status: 'converted',
          typeBefore: 'TEXT',
          typeAfter: 'DATETIME',
          missingBefore: 0,
          missingAfter: 0,
        },
      ],
    });
    const onCleaned = vi.fn().mockResolvedValue(undefined);

    render(
      <ToastProvider>
        <DatasetCleaningTab
          datasetId="11111111-1111-1111-1111-111111111111"
          activeVersion={0}
          columns={[
            { name: 'order_date', detectedType: 'TEXT' },
            { name: 'amount', detectedType: 'NUMERIC' },
          ]}
          onCleaned={onCleaned}
        />
      </ToastProvider>
    );

    // Add step 1: remove_duplicates
    fireEvent.click(screen.getByRole('button', { name: /\+ Add Step/i }));
    expect(screen.getByText(/Queued Steps \(1\)/i)).toBeInTheDocument();

    // Add step 2: convert_column_type -> DATETIME with DMY
    fireEvent.change(screen.getByLabelText(/Operation/i), { target: { value: 'convert_column_type' } });
    fireEvent.change(screen.getByLabelText(/Target Type/i), { target: { value: 'DATETIME' } });
    fireEvent.change(screen.getByLabelText(/Date Interpretation/i), { target: { value: 'DMY' } });
    fireEvent.click(screen.getByRole('button', { name: /\+ Add Step/i }));

    fireEvent.click(screen.getByRole('button', { name: /Create Cleaned Version/i }));

    await waitFor(() => {
      expect(cleanSpy).toHaveBeenCalledWith('11111111-1111-1111-1111-111111111111', {
        sourceVersion: 0,
        operations: [
          { type: 'remove_duplicates' },
          {
            type: 'convert_column_type',
            column: 'order_date',
            targetType: 'DATETIME',
            dateFormatPreference: 'DMY',
          },
        ],
      });
    });

    expect(await screen.findByText(/Before vs\. After Summary \(v0 → v1\)/i)).toBeInTheDocument();
    expect(screen.getByText(/4 → 3/i)).toBeInTheDocument();
    expect(onCleaned).toHaveBeenCalled();
  });

  it('DatasetEdaTab connects FilterBar, Pearson/Spearman toggle, and custom charts', async () => {
    const edaSpy = vi.spyOn(datasetsApi, 'runDatasetEda').mockResolvedValue({
      datasetVersion: 0,
      totalRowsBeforeFilter: 10,
      filteredRowCount: 10,
      columnCount: 2,
      duplicateRowCount: 0,
      excludedIdColumns: [],
      numericStats: [
        {
          column: 'amount',
          count: 10,
          missingCount: 0,
          missingPercent: 0,
          mean: 50,
          median: 45,
          stdDev: 12.5,
          min: 10,
          max: 100,
          q1: 25,
          q3: 75,
          skewness: 0.25,
          outlierCount: 0,
          outlierPercent: 0,
        },
      ],
      categoricalStats: [],
      distributions: [],
      correlation: { method: 'pearson', columns: [], matrix: [] },
    });

    const chartSpy = vi.spyOn(datasetsApi, 'generateDatasetChart').mockResolvedValue({
      datasetVersion: 0,
      chartType: 'bar',
      xColumn: 'region',
      yColumn: 'amount',
      aggregation: 'sum',
      totalRowsBeforeFilter: 10,
      filteredRowCount: 10,
      excludedMissingCount: 0,
      returnedPoints: 1,
      data: [{ label: 'North', value: 250 }],
    });

    function EdaHarness() {
      const [filters, setFilters] = useState([]);
      return (
        <DatasetEdaTab
          datasetId="11111111-1111-1111-1111-111111111111"
          activeVersion={0}
          columns={[
            { name: 'region', detectedType: 'CATEGORICAL' },
            { name: 'amount', detectedType: 'NUMERIC' },
          ]}
          filters={filters}
          onFiltersChange={setFilters}
        />
      );
    }

    render(<EdaHarness />);

    expect(await screen.findByText(/^10 \/ 10$/i)).toBeInTheDocument();

    // Generate chart
    fireEvent.click(screen.getByRole('button', { name: /Generate Chart/i }));
    await waitFor(() => expect(chartSpy).toHaveBeenCalledTimes(1));

    // Add filter -> automatically re-triggers both runDatasetEda and generateDatasetChart
    fireEvent.change(screen.getByLabelText(/^Value$/i), { target: { value: 'North' } });
    fireEvent.click(screen.getByRole('button', { name: /Add Filter/i }));

    await waitFor(() => {
      expect(edaSpy).toHaveBeenLastCalledWith('11111111-1111-1111-1111-111111111111', {
        version: 0,
        correlationMethod: 'pearson',
        filters: [{ column: 'region', operator: 'equals', value: 'North' }],
      });
      expect(chartSpy).toHaveBeenCalledTimes(2);
    });
  });

  it('DatasetDetailPage allows switching active versions cleanly', async () => {
    vi.spyOn(datasetsApi, 'getDataset').mockResolvedValue({
      id: '11111111-1111-1111-1111-111111111111',
      originalFilename: 'sales.csv',
      currentVersion: 1,
      versions: [
        { versionNumber: 0, parentVersion: null },
        { versionNumber: 1, parentVersion: 0 },
      ],
    });
    vi.spyOn(datasetsApi, 'getDatasetProfile').mockResolvedValue({
      rowCount: 10,
      columnCount: 2,
      duplicateCount: 0,
      encoding: 'utf-8',
      delimiter: ',',
      columns: [{ name: 'region', position: 0, detectedType: 'CATEGORICAL', missingCount: 0, uniqueCount: 2, isIdLike: false }],
    });
    vi.spyOn(datasetsApi, 'getDatasetPreview').mockResolvedValue({
      columns: ['region'],
      rows: [{ region: 'North' }],
      page: 0,
      size: 25,
      totalRows: 10,
      totalPages: 1,
    });
    const switchSpy = vi.spyOn(datasetsApi, 'switchDatasetVersion').mockResolvedValue({
      id: '11111111-1111-1111-1111-111111111111',
      currentVersion: 0,
    });

    render(
      <MemoryRouter initialEntries={['/datasets/11111111-1111-1111-1111-111111111111']}>
        <ToastProvider>
          <Routes>
            <Route path="/datasets/:id" element={<DatasetDetailPage />} />
          </Routes>
        </ToastProvider>
      </MemoryRouter>
    );

    const versionSelect = await screen.findByLabelText(/Dataset version/i);
    fireEvent.change(versionSelect, { target: { value: '0' } });

    await waitFor(() => {
      expect(switchSpy).toHaveBeenCalledWith('11111111-1111-1111-1111-111111111111', 0);
    });
  });
});
