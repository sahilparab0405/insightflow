import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import * as reportsApi from '../../api/reportsApi';
import ReportsPage from './ReportsPage';

describe('ReportsPage', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it('loads paged reports, links datasets, and triggers PDF download', async () => {
    const listSpy = vi.spyOn(reportsApi, 'listReports').mockResolvedValue({
      content: [
        {
          id: 42,
          datasetId: 'ds-123',
          datasetName: 'q4_sales.csv',
          datasetVersion: 2,
          analysisId: 9,
          fileName: 'q4_sales-v2-report.pdf',
          sizeBytes: 24576,
          createdAt: '2026-12-17T06:00:00Z',
        },
      ],
      totalPages: 2,
    });
    const downloadSpy = vi
      .spyOn(reportsApi, 'downloadReportPdf')
      .mockResolvedValue('q4_sales-v2-report.pdf');

    render(
      <MemoryRouter>
        <ReportsPage />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('q4_sales-v2-report.pdf')).toBeInTheDocument();
      expect(screen.getByRole('link', { name: 'q4_sales.csv' })).toHaveAttribute(
        'href',
        '/datasets/ds-123'
      );
      expect(screen.getByText('v2')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: 'Download PDF' }));
    await waitFor(() => {
      expect(downloadSpy).toHaveBeenCalledWith(42, 'q4_sales-v2-report.pdf');
    });

    fireEvent.click(screen.getByRole('button', { name: 'Next' }));
    await waitFor(() => {
      expect(listSpy).toHaveBeenCalledWith({ page: 1, size: 10 });
    });
  });

  it('renders error banner on load failure and surfaces Blob error message on download failure', async () => {
    const listSpy = vi
      .spyOn(reportsApi, 'listReports')
      .mockRejectedValueOnce({ response: { data: { message: 'Reports service unavailable' } } })
      .mockResolvedValueOnce({
        content: [
          {
            id: 7,
            datasetId: 'ds-1',
            datasetName: 'sales.csv',
            datasetVersion: 0,
            fileName: 'sales-v0-report.pdf',
            sizeBytes: 1200,
            createdAt: '2026-12-17T06:00:00Z',
          },
        ],
        totalPages: 1,
      });

    vi.spyOn(reportsApi, 'downloadReportPdf').mockRejectedValue(
      new Error('raw')
    );
    vi.spyOn(reportsApi, 'extractApiErrorMessage').mockResolvedValue(
      'Report PDF file is unexpectedly missing from storage.'
    );

    render(
      <MemoryRouter>
        <ReportsPage />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('Reports service unavailable')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    await waitFor(() => {
      expect(screen.getByText('sales-v0-report.pdf')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: 'Download PDF' }));
    await waitFor(() => {
      expect(
        screen.getByText('Report PDF file is unexpectedly missing from storage.')
      ).toBeInTheDocument();
    });
    expect(listSpy).toHaveBeenCalledTimes(2);
  });
});
