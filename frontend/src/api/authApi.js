import { apiClient } from './client';

export async function registerUser({ displayName, email, password }) {
  const response = await apiClient.post('/api/v1/auth/register', {
    displayName,
    email,
    password,
  });
  return response.data;
}

export async function loginUser({ email, password }) {
  const response = await apiClient.post('/api/v1/auth/login', {
    email,
    password,
  });
  return response.data;
}

export async function fetchCurrentUser() {
  const response = await apiClient.get('/api/v1/auth/me');
  return response.data;
}
