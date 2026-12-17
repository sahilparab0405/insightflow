import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import * as datasetsApi from '../../api/datasetsApi';
import { ToastProvider } from '../../context/ToastContext';
import DatasetDetailPage from './DatasetDetailPage';
import DatasetsPage from './DatasetsPage';

describe('DatasetsPage & DatasetDetailPage', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it('lists datasets, uploads a CSV, and opens preview/profile tabs', async () => {
    vi.spyOn(datasetsApi, 'listDatasets').mockResolvedValue({
      content: [
        {
          id: '11111111-1111-1111-1111-111111111111',
          originalFilename: 'sales.csv',
          rowCount: 12,
          columnCount: 2,
          sizeBytes: 512,
          currentVersion: 0,
          status: 'READY',
        },
      ],
      totalPages: 1,
    });
    vi.spyOn(datasetsApi, 'getDataset').mockResolvedValue({
      id: '11111111-1111-1111-1111-111111111111',
      originalFilename: 'sales.csv',
      currentVersion: 0,
    });
    vi.spyOn(datasetsApi, 'getDatasetProfile').mockResolvedValue({
      rowCount: 12,
      columnCount: 2,
      duplicateCount: 0,
      encoding: 'utf-8-sig',
      delimiter: ',',
      columns: [
        { name: 'region', position: 0, detectedType: 'CATEGORICAL', missingCount: 0, uniqueCount: 4, isIdLike: false },
        { name: 'amount', position: 1, detectedType: 'NUMERIC', missingCount: 0, uniqueCount: 12, isIdLike: true },
      ],
    });
    vi.spyOn(datasetsApi, 'getDatasetPreview').mockResolvedValue({
      columns: ['region', 'amount'],
      rows: [{ region: 'North', amount: '1,234.56' }],
      page: 0,
      size: 25,
      totalRows: 12,
      totalPages: 1,
    });

    render(
      <MemoryRouter initialEntries={['/datasets']}>
        <ToastProvider>
          <Routes>
            <Route path="/datasets" element={<DatasetsPage />} />
            <Route path="/datasets/:id" element={<DatasetDetailPage />} />
          </Routes>
        </ToastProvider>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('sales.csv')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByText('Open'));

    await waitFor(() => {
      expect(screen.getByText('1,234.56')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('tab', { name: 'Profile' }));
    expect(screen.getByText('NUMERIC')).toBeInTheDocument();
    expect(screen.getByText('Yes (>95% unique)')).toBeInTheDocument();
  });

  it('navigates back to previous page when deleting the sole remaining dataset on page 1', async () => {
    const listSpy = vi
      .spyOn(datasetsApi, 'listDatasets')
      .mockResolvedValueOnce({
        content: [
          {
            id: '11111111-1111-1111-1111-111111111111',
            originalFilename: 'page0.csv',
            rowCount: 10,
            columnCount: 2,
            sizeBytes: 256,
            currentVersion: 0,
            status: 'READY',
          },
        ],
        totalPages: 2,
      })
      .mockResolvedValueOnce({
        content: [
          {
            id: '22222222-2222-2222-2222-222222222222',
            originalFilename: 'last-on-page1.csv',
            rowCount: 5,
            columnCount: 2,
            sizeBytes: 128,
            currentVersion: 0,
            status: 'READY',
          },
        ],
        totalPages: 2,
      })
      .mockResolvedValueOnce({
        content: [
          {
            id: '11111111-1111-1111-1111-111111111111',
            originalFilename: 'page0.csv',
            rowCount: 10,
            columnCount: 2,
            sizeBytes: 256,
            currentVersion: 0,
            status: 'READY',
          },
        ],
        totalPages: 1,
      });

    vi.spyOn(datasetsApi, 'deleteDataset').mockResolvedValue({});

    render(
      <MemoryRouter initialEntries={['/datasets']}>
        <ToastProvider>
          <DatasetsPage />
        </ToastProvider>
      </MemoryRouter>
    );

    await waitFor(() => expect(screen.getByText('page0.csv')).toBeInTheDocument());
    fireEvent.click(screen.getByRole('button', { name: 'Next' }));
    await waitFor(() => expect(screen.getByText('last-on-page1.csv')).toBeInTheDocument());

    fireEvent.click(screen.getByRole('button', { name: 'Delete' }));
    fireEvent.click(screen.getByRole('button', { name: 'Delete Dataset' }));

    await waitFor(() => {
      expect(datasetsApi.deleteDataset).toHaveBeenCalledWith('22222222-2222-2222-2222-222222222222');
      expect(listSpy).toHaveBeenLastCalledWith({
        page: 0,
        size: 10,
        search: '',
        sort: 'created_desc',
      });
      expect(screen.getByText('page0.csv')).toBeInTheDocument();
    });
  });
});
