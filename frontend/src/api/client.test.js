import { beforeEach, describe, expect, it, vi } from 'vitest';
import { apiClient, setUnauthorizedHandler, warmUpBackendQuietly } from './client';
import { clearAuthSession, getAuthToken, setAuthToken, setStoredUser } from '../utils/authStorage';

describe('Axios Auth & 401 Interceptor', () => {
  beforeEach(() => {
    clearAuthSession();
  });

  it('configures cold-start resilient timeout and handles warm-up failures safely', async () => {
    expect(apiClient.defaults.timeout).toBe(95000);
    await expect(warmUpBackendQuietly()).resolves.toBeNull();
  });

  it('attaches Bearer token on outgoing requests when token is stored', async () => {
    setAuthToken('test-jwt-token');
    let capturedAuthHeader = null;

    apiClient.defaults.adapter = async (config) => {
      capturedAuthHeader = config.headers?.Authorization;
      return {
        data: { ok: true },
        status: 200,
        statusText: 'OK',
        headers: {},
        config,
      };
    };

    await apiClient.get('/api/v1/health');
    expect(capturedAuthHeader).toBe('Bearer test-jwt-token');
  });

  it('clears session and invokes unauthorized handler on 401 response', async () => {
    setAuthToken('expired-token');
    setStoredUser({ email: 'student@example.com' });
    const onUnauthorized = vi.fn();
    setUnauthorizedHandler(onUnauthorized);

    apiClient.defaults.adapter = async (config) => {
      const error = new Error('Unauthorized');
      error.response = { status: 401, data: { code: 'UNAUTHORIZED' }, config };
      throw error;
    };

    await expect(apiClient.get('/api/v1/datasets')).rejects.toThrow('Unauthorized');
    expect(getAuthToken()).toBeNull();
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
  });
});
