import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import * as client from '../../api/client';
import * as dashboardApi from '../../api/dashboardApi';
import * as datasetsApi from '../../api/datasetsApi';
import { ToastProvider } from '../../context/ToastContext';
import DashboardPage from './DashboardPage';

function renderDashboard() {
  return render(
    <MemoryRouter initialEntries={['/dashboard']}>
      <ToastProvider>
        <Routes>
          <Route path="/dashboard" element={<DashboardPage />} />
          <Route path="/datasets/:id" element={<div>Dataset Detail Route</div>} />
        </Routes>
      </ToastProvider>
    </MemoryRouter>
  );
}

const EMPTY_SUMMARY = {
  totalDatasets: 0,
  totalRecords: 0,
  totalAnalyses: 0,
  totalInsights: 0,
  totalReports: 0,
  analysisBreakdown: [
    { type: 'PROFILE', count: 0 },
    { type: 'CLEANING', count: 0 },
    { type: 'EDA', count: 0 },
    { type: 'CHART', count: 0 },
    { type: 'INSIGHTS', count: 0 },
  ],
  insightSeverityBreakdown: { critical: 0, warning: 0, info: 0 },
  recentDatasets: [],
  recentAnalyses: [],
  recentInsights: [],
};

describe('Phase 7 DashboardPage Integration & Edge Cases', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    vi.spyOn(client, 'fetchSystemHealth').mockResolvedValue({ status: 'UP' });
  });

  it('hides Export PNG during loading and empty states and shows live zeros for new users', async () => {
    let resolveSummary;
    vi.spyOn(dashboardApi, 'getDashboardSummary').mockImplementation(
      () =>
        new Promise((resolve) => {
          resolveSummary = resolve;
        })
    );
    vi.spyOn(datasetsApi, 'listDatasets').mockResolvedValue({ content: [], totalPages: 0 });
    vi.spyOn(dashboardApi, 'listAnalyses').mockResolvedValue({ content: [], totalPages: 0 });

    renderDashboard();

    // While loading: Export PNG must be hidden
    expect(screen.queryByRole('button', { name: /Export PNG/i })).not.toBeInTheDocument();

    await act(async () => {
      resolveSummary(EMPTY_SUMMARY);
    });

    expect(await screen.findByText('Total Datasets')).toBeInTheDocument();
    expect(screen.getByText('Total Records')).toBeInTheDocument();
    expect(screen.getByText('Completed Analyses')).toBeInTheDocument();
    expect(screen.getByText('Generated Reports')).toBeInTheDocument();
    expect(screen.getByText('No completed analyses yet')).toBeInTheDocument();
    expect(screen.getAllByText('No active-version insights yet').length).toBeGreaterThanOrEqual(1);
    expect(screen.getByText('No datasets uploaded yet')).toBeInTheDocument();
    // Empty charts must also hide Export PNG
    expect(screen.queryByRole('button', { name: /Export PNG/i })).not.toBeInTheDocument();
  });

  it('renders live metrics, columns vs empty-columns insight badges, multi-page dataset options, and applies filters', async () => {
    vi.spyOn(dashboardApi, 'getDashboardSummary').mockResolvedValue({
      totalDatasets: 2,
      totalRecords: 1540,
      totalAnalyses: 6,
      totalInsights: 3,
      totalReports: 1,
      analysisBreakdown: [
        { type: 'PROFILE', count: 2 },
        { type: 'CLEANING', count: 1 },
        { type: 'EDA', count: 2 },
        { type: 'CHART', count: 0 },
        { type: 'INSIGHTS', count: 1 },
      ],
      insightSeverityBreakdown: { critical: 1, warning: 1, info: 1 },
      recentDatasets: [
        {
          id: '11111111-1111-1111-1111-111111111111',
          originalFilename: 'orders.csv',
          currentVersion: 1,
          rowCount: 1500,
          columnCount: 6,
          sizeBytes: 4096,
          createdAt: '2026-12-16T10:00:00Z',
        },
      ],
      recentAnalyses: [],
      recentInsights: [
        {
          id: 10,
          datasetId: '11111111-1111-1111-1111-111111111111',
          datasetFilename: 'orders.csv',
          datasetVersion: 1,
          analysisId: 50,
          type: 'MISSING_DATA',
          severity: 'CRITICAL',
          title: 'Critical missing values in amount',
          columns: ['amount', 'tax'],
          suggestion: 'Impute or drop missing values.',
        },
        {
          id: 11,
          datasetId: '11111111-1111-1111-1111-111111111111',
          datasetFilename: 'orders.csv',
          datasetVersion: 1,
          analysisId: 50,
          type: 'DUPLICATES',
          severity: 'WARNING',
          title: 'High duplicate row rate',
          columns: [],
          suggestion: 'Remove duplicate rows.',
        },
      ],
    });

    // Simulate paginated dataset list across 2 pages (no datasets omitted)
    const listDatasetsSpy = vi
      .spyOn(datasetsApi, 'listDatasets')
      .mockResolvedValueOnce({
        content: [{ id: '11111111-1111-1111-1111-111111111111', originalFilename: 'orders.csv', status: 'READY' }],
        totalPages: 2,
      })
      .mockResolvedValueOnce({
        content: [{ id: '33333333-3333-3333-3333-333333333333', originalFilename: 'page2_ds.csv', status: 'READY' }],
        totalPages: 2,
      });

    const analysesSpy = vi.spyOn(dashboardApi, 'listAnalyses').mockResolvedValue({
      content: [
        {
          id: 50,
          datasetId: '11111111-1111-1111-1111-111111111111',
          datasetFilename: 'orders.csv',
          datasetVersion: 1,
          type: 'INSIGHTS',
          status: 'COMPLETED',
          startedAt: '2026-12-16T10:05:00Z',
        },
      ],
      totalPages: 1,
    });

    renderDashboard();

    expect(await screen.findByText('1,540')).toBeInTheDocument();
    expect(screen.getByRole('option', { name: 'page2_ds.csv' })).toBeInTheDocument();
    expect(listDatasetsSpy).toHaveBeenCalledTimes(2);
    expect(screen.getAllByRole('button', { name: /Export PNG/i })).toHaveLength(2);

    // Insight columns & dataset-wide fallback rendered
    expect(screen.getByText('amount')).toBeInTheDocument();
    expect(screen.getByText('tax')).toBeInTheDocument();
    expect(screen.getByText('Dataset-wide (all columns)')).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText('Filter by dataset'), {
      target: { value: '33333333-3333-3333-3333-333333333333' },
    });
    fireEvent.change(screen.getByLabelText('Filter by analysis type'), {
      target: { value: 'INSIGHTS' },
    });
    fireEvent.change(screen.getByLabelText('Filter by analysis status'), {
      target: { value: 'COMPLETED' },
    });

    await waitFor(() => {
      expect(analysesSpy).toHaveBeenLastCalledWith({
        datasetId: '33333333-3333-3333-3333-333333333333',
        type: 'INSIGHTS',
        status: 'COMPLETED',
        page: 0,
        size: 5,
      });
    });
  });

  it('quick upload from page > 0 resets to page 0 cleanly without stale overwrite and renders progress', async () => {
    vi.spyOn(dashboardApi, 'getDashboardSummary').mockResolvedValue(EMPTY_SUMMARY);
    vi.spyOn(datasetsApi, 'listDatasets').mockResolvedValue({ content: [], totalPages: 1 });

    let resolveDelayedPage1;
    const analysesSpy = vi
      .spyOn(dashboardApi, 'listAnalyses')
      // 1st call: initial page 0 (totalPages 2)
      .mockResolvedValueOnce({
        content: [
          {
            id: 1,
            datasetId: 'd1',
            datasetFilename: 'p0.csv',
            datasetVersion: 0,
            type: 'PROFILE',
            status: 'COMPLETED',
            startedAt: '2026-12-16T10:00:00Z',
          },
        ],
        totalPages: 2,
      })
      // 2nd call: user navigates to page 1 (delayed resolution)
      .mockImplementationOnce(
        () =>
          new Promise((resolve) => {
            resolveDelayedPage1 = resolve;
          })
      )
      // 3rd call: upload resets to page 0 immediately
      .mockResolvedValueOnce({
        content: [
          {
            id: 99,
            datasetId: '22222222-2222-2222-2222-222222222222',
            datasetFilename: 'quick_fresh.csv',
            datasetVersion: 0,
            type: 'PROFILE',
            status: 'COMPLETED',
            startedAt: '2026-12-16T12:00:00Z',
          },
        ],
        totalPages: 2,
      });

    let triggerProgress;
    let resolveUpload;
    vi.spyOn(datasetsApi, 'uploadDataset').mockImplementation(
      (_file, onProgress) =>
        new Promise((resolve) => {
          triggerProgress = onProgress;
          resolveUpload = resolve;
        })
    );

    const { container } = renderDashboard();
    expect(await screen.findByText('p0.csv')).toBeInTheDocument();

    // Navigate to page 1 (starts slow page-1 request)
    fireEvent.click(screen.getByRole('button', { name: 'Next' }));
    await waitFor(() => {
      expect(analysesSpy).toHaveBeenNthCalledWith(2, {
        datasetId: undefined,
        type: undefined,
        status: undefined,
        page: 1,
        size: 5,
      });
    });

    // Start upload while page 1 request is still in-flight
    const fileInput = container.querySelector('input[type="file"]');
    const file = new File(['a,b,c\n1,2,3\n'], 'quick_fresh.csv', { type: 'text/csv' });
    fireEvent.change(fileInput, { target: { files: [file] } });

    await waitFor(() => expect(triggerProgress).toBeTypeOf('function'));
    await act(async () => {
      triggerProgress(45);
    });
    expect(screen.getByText('Uploading dataset...')).toBeInTheDocument();
    expect(screen.getByText('45%')).toBeInTheDocument();

    await act(async () => {
      resolveUpload({
        id: '22222222-2222-2222-2222-222222222222',
        originalFilename: 'quick_fresh.csv',
        rowCount: 12,
        columnCount: 3,
      });
    });

    expect(await screen.findByRole('link', { name: 'quick_fresh.csv' })).toBeInTheDocument();
    expect(screen.getByText('Page 1 of 2')).toBeInTheDocument();
    expect(analysesSpy).toHaveBeenCalledTimes(3);
    expect(analysesSpy).toHaveBeenLastCalledWith({
      datasetId: undefined,
      type: undefined,
      status: undefined,
      page: 0,
      size: 5,
    });

    // Now the stale delayed page-1 request resolves late: it MUST NOT overwrite page-0 data!
    await act(async () => {
      resolveDelayedPage1({
        content: [
          {
            id: 2,
            datasetId: 'stale',
            datasetFilename: 'stale_page1.csv',
            datasetVersion: 0,
            type: 'EDA',
            status: 'COMPLETED',
            startedAt: '2026-12-16T09:00:00Z',
          },
        ],
        totalPages: 2,
      });
    });

    expect(screen.queryByText('stale_page1.csv')).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'quick_fresh.csv' })).toBeInTheDocument();
    expect(screen.getByText('Page 1 of 2')).toBeInTheDocument();
    expect(screen.getByText(/Open Dataset/i)).toHaveAttribute(
      'href',
      '/datasets/22222222-2222-2222-2222-222222222222'
    );
  });

  it('clears prior upload success banner on failed upload and allows reselecting the same file', async () => {
    vi.spyOn(dashboardApi, 'getDashboardSummary').mockResolvedValue(EMPTY_SUMMARY);
    vi.spyOn(datasetsApi, 'listDatasets').mockResolvedValue({ content: [], totalPages: 1 });
    vi.spyOn(dashboardApi, 'listAnalyses').mockResolvedValue({ content: [], totalPages: 0 });

    const uploadSpy = vi
      .spyOn(datasetsApi, 'uploadDataset')
      .mockResolvedValueOnce({
        id: '22222222-2222-2222-2222-222222222222',
        originalFilename: 'same.csv',
        rowCount: 10,
        columnCount: 2,
      })
      .mockRejectedValueOnce({
        response: { data: { message: 'Malformed CSV on row 3' } },
      });

    const { container } = renderDashboard();
    await screen.findByText('No datasets uploaded yet');

    const fileInput = container.querySelector('input[type="file"]');
    const sameFile = new File(['a,b\n1,2\n'], 'same.csv', { type: 'text/csv' });

    fireEvent.change(fileInput, { target: { files: [sameFile] } });
    expect(await screen.findByText(/Open Dataset/i)).toBeInTheDocument();
    expect(fileInput.value).toBe('');

    // Re-selecting the exact same file works cleanly and failure removes old success banner
    fireEvent.change(fileInput, { target: { files: [sameFile] } });

    await waitFor(() => {
      expect(uploadSpy).toHaveBeenCalledTimes(2);
    });
    expect(await screen.findByText('Malformed CSV on row 3')).toBeInTheDocument();
    expect(screen.queryByText(/Open Dataset/i)).not.toBeInTheDocument();
  });

  it('handles dataset-list filter error and retry without hiding summary or Export PNG logic', async () => {
    vi.spyOn(dashboardApi, 'getDashboardSummary').mockResolvedValue(EMPTY_SUMMARY);
    const listDatasetsSpy = vi
      .spyOn(datasetsApi, 'listDatasets')
      .mockRejectedValueOnce({ response: { data: { message: 'Datasets service unreachable' } } })
      .mockResolvedValueOnce({
        content: [{ id: '44444444-4444-4444-4444-444444444444', originalFilename: 'recovered.csv', status: 'READY' }],
        totalPages: 1,
      });
    vi.spyOn(dashboardApi, 'listAnalyses').mockResolvedValue({ content: [], totalPages: 0 });

    renderDashboard();

    expect(await screen.findByText('Datasets service unreachable')).toBeInTheDocument();
    const datasetSelect = screen.getByLabelText('Filter by dataset');
    expect(datasetSelect).toBeDisabled();

    const alertRegion = screen.getByText('Dataset filter unavailable').closest('[role="alert"]');
    fireEvent.click(within(alertRegion).getByRole('button', { name: /Try again/i }));

    await waitFor(() => {
      expect(listDatasetsSpy).toHaveBeenCalledTimes(2);
      expect(screen.queryByText('Datasets service unreachable')).not.toBeInTheDocument();
    });
    expect(screen.getByLabelText('Filter by dataset')).not.toBeDisabled();
    expect(screen.getByRole('option', { name: 'recovered.csv' })).toBeInTheDocument();
  });

  it('handles analyses table error/retry and pagination plus hides Export PNG on summary error', async () => {
    const summarySpy = vi
      .spyOn(dashboardApi, 'getDashboardSummary')
      .mockRejectedValueOnce({ response: { data: { message: 'Summary unavailable' } } })
      .mockResolvedValueOnce(EMPTY_SUMMARY);
    vi.spyOn(datasetsApi, 'listDatasets').mockResolvedValue({ content: [], totalPages: 0 });
    const analysesSpy = vi
      .spyOn(dashboardApi, 'listAnalyses')
      .mockRejectedValueOnce({ response: { data: { message: 'Analyses unavailable' } } })
      .mockResolvedValueOnce({
        content: [
          {
            id: 1,
            datasetId: 'd1',
            datasetFilename: 'page0.csv',
            datasetVersion: 0,
            type: 'PROFILE',
            status: 'COMPLETED',
            startedAt: '2026-12-16T10:00:00Z',
          },
        ],
        totalPages: 2,
      })
      .mockResolvedValueOnce({
        content: [
          {
            id: 2,
            datasetId: 'd1',
            datasetFilename: 'page1.csv',
            datasetVersion: 0,
            type: 'EDA',
            status: 'COMPLETED',
            startedAt: '2026-12-16T10:05:00Z',
          },
        ],
        totalPages: 2,
      });

    renderDashboard();

    // Summary error hides Export PNG on ChartCards and retries
    expect((await screen.findAllByText('Summary unavailable')).length).toBeGreaterThanOrEqual(1);
    expect(screen.queryByRole('button', { name: /Export PNG/i })).not.toBeInTheDocument();
    fireEvent.click(screen.getAllByRole('button', { name: /Try again/i })[0]);

    await waitFor(() => {
      expect(summarySpy).toHaveBeenCalledTimes(2);
      expect(screen.queryByText('Summary unavailable')).not.toBeInTheDocument();
    });

    // Analyses error retries cleanly, then paginates to page 1
    expect(await screen.findByText('Analyses unavailable')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /Try again/i }));

    expect(await screen.findByText('page0.csv')).toBeInTheDocument();
    expect(screen.getByText('Page 1 of 2')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Next' }));

    await waitFor(() => {
      expect(analysesSpy).toHaveBeenNthCalledWith(3, {
        datasetId: undefined,
        type: undefined,
        status: undefined,
        page: 1,
        size: 5,
      });
    });
    expect(await screen.findByText('page1.csv')).toBeInTheDocument();
    expect(screen.getByText('Page 2 of 2')).toBeInTheDocument();
  });

  it('prevents older summary request from overwriting newer summary, loading, or error state', async () => {
    let resolveSummary1;
    let resolveSummary2;
    let rejectSummary3;
    const summarySpy = vi
      .spyOn(dashboardApi, 'getDashboardSummary')
      .mockImplementationOnce(() => new Promise((resolve) => { resolveSummary1 = resolve; }))
      .mockImplementationOnce(() => new Promise((resolve) => { resolveSummary2 = resolve; }))
      .mockImplementationOnce(() => new Promise((_, reject) => { rejectSummary3 = reject; }));

    vi.spyOn(datasetsApi, 'listDatasets').mockResolvedValue({ content: [], totalPages: 1 });
    vi.spyOn(dashboardApi, 'listAnalyses').mockResolvedValue({ content: [], totalPages: 0 });
    vi.spyOn(datasetsApi, 'uploadDataset').mockResolvedValue({
      id: 'new-1',
      originalFilename: 'newer_upload.csv',
      rowCount: 10,
      columnCount: 2,
    });

    const { container } = renderDashboard();
    expect(screen.getByLabelText('Loading recent datasets...')).toBeInTheDocument();
    expect(summarySpy).toHaveBeenCalledTimes(1);

    // Quick Upload starts newer summary request #2 while initial request #1 is still pending
    const fileInput = container.querySelector('input[type="file"]');
    fireEvent.change(fileInput, {
      target: { files: [new File(['a,b\n1,2\n'], 'newer_upload.csv', { type: 'text/csv' })] },
    });

    await waitFor(() => expect(summarySpy).toHaveBeenCalledTimes(2));

    // Resolve newer request #2 first -> loading ends and newer summary renders
    await act(async () => {
      resolveSummary2({
        ...EMPTY_SUMMARY,
        totalDatasets: 2,
        totalRecords: 999,
        totalAnalyses: 3,
        analysisBreakdown: [{ type: 'PROFILE', count: 3 }],
        recentDatasets: [
          {
            id: 'new-1',
            originalFilename: 'fresh_summary.csv',
            currentVersion: 0,
            rowCount: 999,
            columnCount: 2,
            sizeBytes: 512,
          },
        ],
      });
    });

    expect(await screen.findByText('999')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'fresh_summary.csv' })).toBeInTheDocument();
    expect(screen.queryByLabelText('Loading recent datasets...')).not.toBeInTheDocument();

    // Now older request #1 resolves last with stale metrics -> MUST NOT overwrite #2
    await act(async () => {
      resolveSummary1({
        ...EMPTY_SUMMARY,
        totalDatasets: 1,
        totalRecords: 111,
        totalAnalyses: 1,
        recentDatasets: [
          {
            id: 'old-1',
            originalFilename: 'stale_summary.csv',
            currentVersion: 0,
            rowCount: 111,
            columnCount: 2,
            sizeBytes: 128,
          },
        ],
      });
    });

    expect(screen.getByText('999')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'fresh_summary.csv' })).toBeInTheDocument();
    expect(screen.queryByText('111')).not.toBeInTheDocument();
    expect(screen.queryByText('stale_summary.csv')).not.toBeInTheDocument();

    // Next upload starts request #3 which fails -> error state IS controlled by latest request #3
    fireEvent.change(fileInput, {
      target: { files: [new File(['a,b\n1,2\n'], 'newer_upload2.csv', { type: 'text/csv' })] },
    });
    await waitFor(() => expect(summarySpy).toHaveBeenCalledTimes(3));

    await act(async () => {
      rejectSummary3({ response: { data: { message: 'Latest summary failure' } } });
    });

    expect((await screen.findAllByText('Latest summary failure')).length).toBeGreaterThanOrEqual(1);
    expect(screen.queryByLabelText('Loading recent datasets...')).not.toBeInTheDocument();
  });

  it('prevents older multi-page dataset options request from overwriting newer options, loading, or error state', async () => {
    let resolveOldPage1;
    let resolveNewOptions;
    let rejectLatestOptions;
    const listDatasetsSpy = vi
      .spyOn(datasetsApi, 'listDatasets')
      // Request #1 page 0 resolves quickly indicating totalPages: 2
      .mockResolvedValueOnce({
        content: [{ id: 'old-0', originalFilename: 'old_p0.csv', status: 'READY' }],
        totalPages: 2,
      })
      // Request #1 page 1 stays pending (slow multi-page completion)
      .mockImplementationOnce(() => new Promise((resolve) => { resolveOldPage1 = resolve; }))
      // Request #2 (triggered by Quick Upload) completes fast with single page
      .mockImplementationOnce(() => new Promise((resolve) => { resolveNewOptions = resolve; }))
      // Request #3 (triggered by second Quick Upload) fails
      .mockImplementationOnce(() => new Promise((_, reject) => { rejectLatestOptions = reject; }));

    vi.spyOn(dashboardApi, 'getDashboardSummary').mockResolvedValue(EMPTY_SUMMARY);
    vi.spyOn(dashboardApi, 'listAnalyses').mockResolvedValue({ content: [], totalPages: 0 });
    vi.spyOn(datasetsApi, 'uploadDataset').mockResolvedValue({
      id: 'ds-fresh',
      originalFilename: 'fresh_opt.csv',
      rowCount: 5,
      columnCount: 2,
    });

    const { container } = renderDashboard();

    // Wait until request #1 starts its slow page 1 fetch (call 2)
    await waitFor(() => expect(listDatasetsSpy).toHaveBeenCalledTimes(2));
    expect(screen.getByLabelText('Filter by dataset')).toBeDisabled();
    expect(screen.getByRole('option', { name: 'Loading datasets...' })).toBeInTheDocument();

    // Trigger Quick Upload -> starts newer dataset options request #2 while #1 page 1 is pending
    const fileInput = container.querySelector('input[type="file"]');
    fireEvent.change(fileInput, {
      target: { files: [new File(['a,b\n1,2\n'], 'fresh_opt.csv', { type: 'text/csv' })] },
    });

    await waitFor(() => expect(listDatasetsSpy).toHaveBeenCalledTimes(3));

    // Resolve newer request #2 first -> enables dropdown with fresh_opt.csv
    await act(async () => {
      resolveNewOptions({
        content: [{ id: 'ds-fresh', originalFilename: 'fresh_opt.csv', status: 'READY' }],
        totalPages: 1,
      });
    });

    await waitFor(() => {
      expect(screen.getByLabelText('Filter by dataset')).not.toBeDisabled();
    });
    expect(screen.getByRole('option', { name: 'fresh_opt.csv' })).toBeInTheDocument();

    // Now older multi-page request #1 page 1 finishes last -> MUST NOT overwrite #2 options or loading state
    await act(async () => {
      resolveOldPage1({
        content: [{ id: 'old-1', originalFilename: 'stale_p1.csv', status: 'READY' }],
        totalPages: 2,
      });
    });

    expect(screen.getByRole('option', { name: 'fresh_opt.csv' })).toBeInTheDocument();
    expect(screen.queryByRole('option', { name: 'old_p0.csv' })).not.toBeInTheDocument();
    expect(screen.queryByRole('option', { name: 'stale_p1.csv' })).not.toBeInTheDocument();
    expect(screen.getByLabelText('Filter by dataset')).not.toBeDisabled();
    expect(screen.queryByText('Dataset filter unavailable')).not.toBeInTheDocument();

    // Second Quick Upload starts request #3 which fails -> error state and disabled dropdown come from latest request #3
    fireEvent.change(fileInput, {
      target: { files: [new File(['a,b\n1,2\n'], 'fail_opt.csv', { type: 'text/csv' })] },
    });
    await waitFor(() => expect(listDatasetsSpy).toHaveBeenCalledTimes(4));

    await act(async () => {
      rejectLatestOptions({ response: { data: { message: 'Latest options failure' } } });
    });

    expect(await screen.findByText('Latest options failure')).toBeInTheDocument();
    expect(screen.getByLabelText('Filter by dataset')).toBeDisabled();
  });
});
