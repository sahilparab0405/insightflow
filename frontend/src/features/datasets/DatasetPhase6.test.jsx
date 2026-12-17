import { useState } from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import * as datasetsApi from '../../api/datasetsApi';
import { ToastProvider } from '../../context/ToastContext';
import DatasetDetailPage from './DatasetDetailPage';
import DatasetInsightsTab from './DatasetInsightsTab';

describe('Phase 6 Deterministic Insights UI', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it('renders ungenerated state and generates insights with excluded ID metadata and severity filtering', async () => {
    vi.spyOn(datasetsApi, 'getDatasetInsights').mockResolvedValue({
      datasetId: '11111111-1111-1111-1111-111111111111',
      datasetVersion: 0,
      analysisId: null,
      generated: false,
      generatedAt: null,
      filters: [],
      excludedIdColumns: [],
      insights: [],
    });

    const genSpy = vi.spyOn(datasetsApi, 'generateDatasetInsights').mockResolvedValue({
      datasetId: '11111111-1111-1111-1111-111111111111',
      datasetVersion: 0,
      analysisId: 42,
      generated: true,
      generatedAt: '2026-12-16T15:00:00Z',
      filters: [],
      excludedIdColumns: ['order_id'],
      insights: [
        {
          id: 1,
          type: 'MISSING_DATA',
          severity: 'CRITICAL',
          title: "Column 'revenue' has 40.0% missing values",
          description: "4 out of 10 rows in 'revenue' are missing.",
          columns: ['revenue'],
          evidence: { missingCount: 4, missingPercent: 40.0 },
          suggestion: "Fill missing values in 'revenue'.",
        },
        {
          id: 2,
          type: 'DUPLICATES',
          severity: 'INFO',
          title: 'Dataset contains 1 duplicate row',
          description: '1 duplicate row beyond first occurrence found.',
          columns: [],
          evidence: { duplicateCount: 1, duplicatePercent: 10.0 },
          suggestion: 'Review duplicate rows before exporting.',
        },
      ],
    });

    render(
      <DatasetInsightsTab
        datasetId="11111111-1111-1111-1111-111111111111"
        activeVersion={0}
        columns={[{ name: 'revenue', detectedType: 'NUMERIC' }]}
        filters={[]}
        onFiltersChange={vi.fn()}
      />
    );

    expect(await screen.findByText(/No insights generated yet for v0/i)).toBeInTheDocument();

    fireEvent.click(screen.getAllByRole('button', { name: /Generate Insights/i })[0]);

    await waitFor(() => {
      expect(genSpy).toHaveBeenCalledWith('11111111-1111-1111-1111-111111111111', {
        version: 0,
        filters: [],
      });
    });

    expect(await screen.findByText("Column 'revenue' has 40.0% missing values")).toBeInTheDocument();
    expect(screen.getByText('Dataset contains 1 duplicate row')).toBeInTheDocument();
    expect(screen.getByText('order_id')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: /CRITICAL \(1\)/i }));
    expect(screen.getByText("Column 'revenue' has 40.0% missing values")).toBeInTheDocument();
    expect(screen.queryByText('Dataset contains 1 duplicate row')).not.toBeInTheDocument();
  });

  it('detects filter mismatch and allows restoring saved filters', async () => {
    const savedFilter = [{ column: 'region', operator: 'equals', value: 'North', valueTo: null }];
    vi.spyOn(datasetsApi, 'getDatasetInsights').mockResolvedValue({
      datasetId: '11111111-1111-1111-1111-111111111111',
      datasetVersion: 0,
      analysisId: 55,
      generated: true,
      generatedAt: '2026-12-16T15:01:00Z',
      filters: savedFilter,
      excludedIdColumns: [],
      insights: [],
    });

    function Wrapper() {
      const [filters, setFilters] = useState([]);
      return (
        <DatasetInsightsTab
          datasetId="11111111-1111-1111-1111-111111111111"
          activeVersion={0}
          columns={[{ name: 'region', detectedType: 'CATEGORICAL' }]}
          filters={filters}
          onFiltersChange={setFilters}
        />
      );
    }

    render(<Wrapper />);

    expect(await screen.findByText(/Filter context differs from displayed insights/i)).toBeInTheDocument();
    expect(screen.getByText(/No issues or strong patterns detected/i)).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: /Restore Saved Filters/i }));

    await waitFor(() => {
      expect(screen.queryByText(/Filter context differs from displayed insights/i)).not.toBeInTheDocument();
    });
  });

  it('wires DatasetInsightsTab inside DatasetDetailPage Insights tab', async () => {
    vi.spyOn(datasetsApi, 'getDataset').mockResolvedValue({
      id: '11111111-1111-1111-1111-111111111111',
      originalFilename: 'orders.csv',
      status: 'READY',
      currentVersion: 0,
      rowCount: 10,
      columnCount: 2,
      sizeBytes: 120,
      createdAt: '2026-12-16T10:00:00Z',
      versions: [
        {
          versionNumber: 0,
          parentVersion: null,
          status: 'READY',
          storedName: 'v0.csv',
          sizeBytes: 120,
          rowCount: 10,
          columnCount: 2,
          operations: [],
          active: true,
        },
      ],
    });
    vi.spyOn(datasetsApi, 'getDatasetProfile').mockResolvedValue({
      datasetVersion: 0,
      rowCount: 10,
      columnCount: 2,
      duplicateCount: 0,
      encoding: 'utf-8',
      delimiter: ',',
      columns: [{ name: 'revenue', detectedType: 'NUMERIC', missingCount: 0, uniqueCount: 10 }],
    });
    vi.spyOn(datasetsApi, 'getDatasetPreview').mockResolvedValue({
      columns: ['revenue'],
      rows: [{ revenue: 100 }],
      totalPages: 1,
    });
    const getInsightsSpy = vi.spyOn(datasetsApi, 'getDatasetInsights').mockResolvedValue({
      datasetId: '11111111-1111-1111-1111-111111111111',
      datasetVersion: 0,
      analysisId: 99,
      generated: true,
      generatedAt: '2026-12-16T15:02:00Z',
      filters: [],
      excludedIdColumns: [],
      insights: [
        {
          id: 10,
          type: 'SKEWNESS',
          severity: 'INFO',
          title: "Column 'revenue' shows strong positive skewness",
          description: 'Skewness is 2.1.',
          columns: ['revenue'],
          evidence: { skewness: 2.1 },
          suggestion: 'Consider reviewing high-end outliers.',
        },
      ],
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

    const insightsTab = await screen.findByRole('tab', { name: 'Insights' });
    fireEvent.click(insightsTab);

    await waitFor(() => {
      expect(getInsightsSpy).toHaveBeenCalledWith('11111111-1111-1111-1111-111111111111', { version: 0 });
    });
    expect(await screen.findByText("Column 'revenue' shows strong positive skewness")).toBeInTheDocument();
  });
});
