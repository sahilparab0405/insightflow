import { useState } from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import * as reportsApi from '../../api/reportsApi';
import { ToastProvider } from '../../context/ToastContext';
import DatasetReportsTab from './DatasetReportsTab';

function renderWithToast(ui) {
  return render(<ToastProvider>{ui}</ToastProvider>);
}

const sampleColumns = [
  { name: 'region', detectedType: 'CATEGORICAL' },
  { name: 'revenue', detectedType: 'NUMERIC' },
];

describe('DatasetReportsTab', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it('exports CSV and JSON analytical summaries with active version and filters', async () => {
    vi.spyOn(reportsApi, 'listReports').mockResolvedValue({ content: [], totalPages: 0 });
    const exportSpy = vi
      .spyOn(reportsApi, 'exportDatasetSummary')
      .mockResolvedValue('sales-v1-summary.csv');

    const activeFilters = [{ column: 'region', operator: 'equals', value: 'North' }];
    renderWithToast(
      <DatasetReportsTab
        datasetId="ds-1"
        activeVersion={1}
        columns={sampleColumns}
        filters={activeFilters}
        onFiltersChange={vi.fn()}
      />
    );

    await waitFor(() => {
      expect(screen.getByText('No reports exported for this dataset')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: 'Export CSV Summary' }));
    await waitFor(() => {
      expect(exportSpy).toHaveBeenCalledWith('ds-1', {
        format: 'csv',
        datasetVersion: 1,
        filters: activeFilters,
      });
    });

    fireEvent.click(screen.getByRole('button', { name: 'Export JSON Summary' }));
    await waitFor(() => {
      expect(exportSpy).toHaveBeenCalledWith('ds-1', {
        format: 'json',
        datasetVersion: 1,
        filters: activeFilters,
      });
    });
  });

  it('generates PDF report with custom title and chart specs, refreshes table, and triggers download', async () => {
    const listSpy = vi
      .spyOn(reportsApi, 'listReports')
      .mockResolvedValueOnce({ content: [], totalPages: 0 })
      .mockResolvedValueOnce({
        content: [
          {
            id: 99,
            datasetId: 'ds-1',
            datasetName: 'sales.csv',
            datasetVersion: 2,
            fileName: 'sales-v2-report.pdf',
            sizeBytes: 18432,
            createdAt: '2026-12-17T06:10:00Z',
          },
        ],
        totalPages: 1,
      });
    const genSpy = vi.spyOn(reportsApi, 'generateDatasetReport').mockResolvedValue({
      id: 99,
      datasetId: 'ds-1',
      datasetName: 'sales.csv',
      datasetVersion: 2,
      fileName: 'sales-v2-report.pdf',
      sizeBytes: 18432,
      createdAt: '2026-12-17T06:10:00Z',
    });
    const dlSpy = vi
      .spyOn(reportsApi, 'downloadReportPdf')
      .mockResolvedValue('sales-v2-report.pdf');

    renderWithToast(
      <DatasetReportsTab
        datasetId="ds-1"
        activeVersion={2}
        columns={sampleColumns}
        filters={[]}
        onFiltersChange={vi.fn()}
      />
    );

    await waitFor(() => {
      expect(listSpy).toHaveBeenCalledTimes(1);
    });

    fireEvent.change(screen.getByLabelText('Custom Report Title (optional)'), {
      target: { value: 'Executive Summary' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Add' }));
    fireEvent.click(screen.getByRole('button', { name: 'Generate PDF Report' }));

    await waitFor(() => {
      expect(genSpy).toHaveBeenCalledWith('ds-1', {
        datasetVersion: 2,
        title: 'Executive Summary',
        includeRawStats: true,
        includeInsights: true,
        charts: [{ chartType: 'bar', xColumn: 'region', aggregation: 'count', bins: 12 }],
        filters: [],
      });
      expect(dlSpy).toHaveBeenCalledWith(99, 'sales-v2-report.pdf');
      expect(screen.getByText('sales-v2-report.pdf')).toBeInTheDocument();
    });
  });

  it('parses Blob error payloads cleanly into JSON message via extractApiErrorMessage', async () => {
    const errorBlob = new Blob(
      [JSON.stringify({ message: 'Analytics processing timed out after 30 seconds.' })],
      { type: 'application/json' }
    );
    const msg = await reportsApi.extractApiErrorMessage(
      { response: { data: errorBlob } },
      'Fallback error'
    );
    expect(msg).toBe('Analytics processing timed out after 30 seconds.');
  });

  it('adds, removes, and clears filters via FilterBar before exporting', async () => {
    vi.spyOn(reportsApi, 'listReports').mockResolvedValue({ content: [], totalPages: 0 });
    const exportSpy = vi
      .spyOn(reportsApi, 'exportDatasetSummary')
      .mockResolvedValue('sales-v0-summary.csv');

    function StatefulReportsWrapper() {
      const [filters, setFilters] = useState([]);
      return (
        <DatasetReportsTab
          datasetId="ds-1"
          activeVersion={0}
          columns={sampleColumns}
          filters={filters}
          onFiltersChange={setFilters}
        />
      );
    }

    renderWithToast(<StatefulReportsWrapper />);
    await waitFor(() => {
      expect(screen.getByText('No reports exported for this dataset')).toBeInTheDocument();
    });

    fireEvent.change(screen.getByLabelText('Value'), { target: { value: 'South' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add Filter' }));
    expect(screen.getByText('region equals South')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Export CSV Summary' }));
    await waitFor(() => {
      expect(exportSpy).toHaveBeenLastCalledWith('ds-1', {
        format: 'csv',
        datasetVersion: 0,
        filters: [{ column: 'region', operator: 'equals', value: 'South' }],
      });
    });

    fireEvent.click(screen.getByRole('button', { name: 'Remove filter region' }));
    expect(screen.queryByText('region equals South')).not.toBeInTheDocument();

    fireEvent.change(screen.getByLabelText('Value'), { target: { value: 'East' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add Filter' }));
    expect(screen.getByText('region equals East')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Clear all' }));
    expect(screen.queryByText('region equals East')).not.toBeInTheDocument();
  });

  it('propagates FilterBar filters and active dataset version into PDF report generation', async () => {
    vi.spyOn(reportsApi, 'listReports').mockResolvedValue({ content: [], totalPages: 0 });
    const genSpy = vi.spyOn(reportsApi, 'generateDatasetReport').mockResolvedValue({
      id: 105,
      datasetId: 'ds-1',
      datasetName: 'sales.csv',
      datasetVersion: 3,
      fileName: 'sales-v3-report.pdf',
      sizeBytes: 20480,
      createdAt: '2026-12-17T07:30:00Z',
    });
    const dlSpy = vi
      .spyOn(reportsApi, 'downloadReportPdf')
      .mockResolvedValue('sales-v3-report.pdf');

    function StatefulPdfReportsWrapper() {
      const [filters, setFilters] = useState([]);
      return (
        <DatasetReportsTab
          datasetId="ds-1"
          activeVersion={3}
          columns={sampleColumns}
          filters={filters}
          onFiltersChange={setFilters}
        />
      );
    }

    renderWithToast(<StatefulPdfReportsWrapper />);
    await waitFor(() => {
      expect(screen.getByText('No reports exported for this dataset')).toBeInTheDocument();
    });

    fireEvent.change(screen.getByLabelText('Value'), { target: { value: 'North' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add Filter' }));
    expect(screen.getByText('region equals North')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Generate PDF Report' }));

    await waitFor(() => {
      expect(genSpy).toHaveBeenCalledWith('ds-1', {
        datasetVersion: 3,
        title: '',
        includeRawStats: true,
        includeInsights: true,
        charts: [],
        filters: [{ column: 'region', operator: 'equals', value: 'North' }],
      });
      expect(dlSpy).toHaveBeenCalledWith(105, 'sales-v3-report.pdf');
    });
  });
});
