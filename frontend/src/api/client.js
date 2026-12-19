import axios from 'axios';
import { clearAuthSession, getAuthToken } from '../utils/authStorage';

const rawBaseUrl = import.meta.env.VITE_API_BASE_URL || '';
const baseURL = rawBaseUrl.replace(/\/+$/, '');

let unauthorizedHandler = () => {
  if (
    typeof window !== 'undefined' &&
    window.location.pathname !== '/login' &&
    window.location.pathname !== '/register'
  ) {
    window.location.assign('/login');
  }
};

export function setUnauthorizedHandler(handler) {
  unauthorizedHandler = handler;
}

export const apiClient = axios.create({
  baseURL,
  timeout: 95000,
});

apiClient.interceptors.request.use((config) => {
  const token = getAuthToken();
  if (token) {
    config.headers = config.headers || {};
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

apiClient.interceptors.response.use(
  (response) => response,
  (error) => {
    if (error.response?.status === 401) {
      clearAuthSession();
      unauthorizedHandler();
    }
    return Promise.reject(error);
  }
);

export async function fetchSystemHealth() {
  const response = await apiClient.get('/api/v1/health');
  return response.data;
}

export async function warmUpBackendQuietly() {
  if (!baseURL) {
    return null;
  }
  try {
    return await fetchSystemHealth();
  } catch {
    return null;
  }
}
