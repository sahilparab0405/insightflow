import { apiClient } from './client';

export async function uploadDataset(file, onUploadProgress) {
  const formData = new FormData();
  formData.append('file', file);
  const response = await apiClient.post('/api/v1/datasets', formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
    onUploadProgress: (evt) => {
      if (onUploadProgress && evt.total) {
        onUploadProgress(Math.round((evt.loaded * 100) / evt.total));
      }
    },
  });
  return response.data;
}

export async function listDatasets({ page = 0, size = 10, search = '', sort = 'created_desc' } = {}) {
  const params = { page, size, sort };
  if (search && search.trim()) {
    params.search = search.trim();
  }
  const response = await apiClient.get('/api/v1/datasets', { params });
  return response.data;
}

export async function getDataset(id, version) {
  const params = version !== undefined ? { version } : {};
  const response = await apiClient.get(`/api/v1/datasets/${id}`, { params });
  return response.data;
}

export async function getDatasetVersions(id) {
  const response = await apiClient.get(`/api/v1/datasets/${id}/versions`);
  return response.data;
}

export async function switchDatasetVersion(id, version) {
  const response = await apiClient.patch(`/api/v1/datasets/${id}/active-version`, { version });
  return response.data;
}

export async function getDatasetPreview(id, { version, page = 0, size = 25 } = {}) {
  const params = { page, size };
  if (version !== undefined) {
    params.version = version;
  }
  const response = await apiClient.get(`/api/v1/datasets/${id}/preview`, { params });
  return response.data;
}

export async function getDatasetProfile(id, version) {
  const params = version !== undefined ? { version } : {};
  const response = await apiClient.get(`/api/v1/datasets/${id}/profile`, { params });
  return response.data;
}

export async function cleanDataset(id, { sourceVersion, operations }) {
  const payload = { operations };
  if (sourceVersion !== undefined && sourceVersion !== null) {
    payload.sourceVersion = sourceVersion;
  }
  const response = await apiClient.post(`/api/v1/datasets/${id}/clean`, payload);
  return response.data;
}

export async function runDatasetEda(id, { version, correlationMethod = 'pearson', filters = [] } = {}) {
  const payload = { correlationMethod, filters };
  if (version !== undefined && version !== null) {
    payload.version = version;
  }
  const response = await apiClient.post(`/api/v1/datasets/${id}/eda`, payload);
  return response.data;
}

export async function generateDatasetChart(
  id,
  { version, chartType, xColumn, yColumn, aggregation = 'count', bins = 12, filters = [] }
) {
  const payload = { chartType, xColumn, aggregation, bins, filters };
  if (version !== undefined && version !== null) {
    payload.version = version;
  }
  if (yColumn) {
    payload.yColumn = yColumn;
  }
  const response = await apiClient.post(`/api/v1/datasets/${id}/charts`, payload);
  return response.data;
}

export async function generateDatasetInsights(id, { version, filters = [] } = {}) {
  const payload = { filters };
  if (version !== undefined && version !== null) {
    payload.version = version;
  }
  const response = await apiClient.post(`/api/v1/datasets/${id}/insights`, payload);
  return response.data;
}

export async function getDatasetInsights(id, { version } = {}) {
  const params = {};
  if (version !== undefined && version !== null) {
    params.version = version;
  }
  const response = await apiClient.get(`/api/v1/datasets/${id}/insights`, { params });
  return response.data;
}

export async function deleteDataset(id) {
  await apiClient.delete(`/api/v1/datasets/${id}`);
}
