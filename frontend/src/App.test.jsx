import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import * as authApi from './api/authApi';
import * as client from './api/client';
import * as dashboardApi from './api/dashboardApi';
import * as datasetsApi from './api/datasetsApi';
import * as reportsApi from './api/reportsApi';
import { clearAuthSession, setAuthToken, setStoredUser } from './utils/authStorage';
import App from './App';

describe('App Shell, Protected Routes & Auth Integration', () => {
  beforeEach(() => {
    clearAuthSession();
    vi.restoreAllMocks();
  });

  it('redirects unauthenticated users to /login', async () => {
    render(
      <MemoryRouter initialEntries={['/datasets']}>
        <App />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: 'Sign in to your account' })).toBeInTheDocument();
    });
  });

  it('renders authenticated shell, navigates routes, and toggles theme/drawer', async () => {
    setAuthToken('valid-token');
    setStoredUser({ id: 1, email: 'user@example.com', displayName: 'Test User' });
    vi.spyOn(authApi, 'fetchCurrentUser').mockResolvedValue({
      id: 1,
      email: 'user@example.com',
      displayName: 'Test User',
    });
    vi.spyOn(client, 'fetchSystemHealth').mockResolvedValue({ status: 'UP' });
    vi.spyOn(dashboardApi, 'getDashboardSummary').mockResolvedValue({
      totalDatasets: 0,
      totalRecords: 0,
      totalAnalyses: 0,
      totalInsights: 0,
      totalReports: 0,
      analysisBreakdown: [],
      insightSeverityBreakdown: { critical: 0, warning: 0, info: 0 },
      recentDatasets: [],
      recentAnalyses: [],
      recentInsights: [],
    });
    vi.spyOn(dashboardApi, 'listAnalyses').mockResolvedValue({ content: [], totalPages: 0 });
    vi.spyOn(datasetsApi, 'listDatasets').mockResolvedValue({ content: [], totalPages: 0 });
    vi.spyOn(reportsApi, 'listReports').mockResolvedValue({ content: [], totalPages: 0 });

    render(
      <MemoryRouter initialEntries={['/dashboard']}>
        <App />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();
      expect(screen.getByText('UP')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('link', { name: 'Datasets' }));
    await waitFor(() => {
      expect(screen.getByText('No datasets uploaded yet')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('link', { name: 'Reports' }));
    await waitFor(() => {
      expect(screen.getByText('No reports generated yet')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('link', { name: 'Settings' }));
    fireEvent.click(screen.getByRole('button', { name: 'Switch to Light Mode' }));
    expect(document.documentElement.classList.contains('dark')).toBe(false);

    const aside = screen.getByLabelText('Primary navigation');
    expect(aside.className).toContain('-translate-x-full');
    fireEvent.click(screen.getByRole('button', { name: 'Open navigation menu' }));
    expect(aside.className).toContain('translate-x-0');
    fireEvent.keyDown(window, { key: 'Escape' });
    expect(aside.className).toContain('-translate-x-full');

    fireEvent.click(screen.getByRole('button', { name: 'Open navigation menu' }));
    expect(aside.className).toContain('translate-x-0');
    fireEvent.click(screen.getByRole('button', { name: 'Close navigation menu' }));
    expect(aside.className).toContain('-translate-x-full');
  });
});
