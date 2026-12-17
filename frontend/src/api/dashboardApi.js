import { apiClient } from './client';

export async function getDashboardSummary() {
  const response = await apiClient.get('/api/v1/dashboard/summary');
  return response.data;
}

export async function listAnalyses({ datasetId, type, status, page = 0, size = 10 } = {}) {
  const params = { page, size };
  if (datasetId) {
    params.datasetId = datasetId;
  }
  if (type) {
    params.type = type;
  }
  if (status) {
    params.status = status;
  }
  const response = await apiClient.get('/api/v1/analyses', { params });
  return response.data;
}
