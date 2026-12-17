import { apiClient } from './client';

export function formatBytes(bytes) {
  if (bytes === null || bytes === undefined || Number.isNaN(Number(bytes))) {
    return '—';
  }
  const n = Number(bytes);
  if (n < 1024) return `${n} B`;
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`;
  return `${(n / (1024 * 1024)).toFixed(2)} MB`;
}

export function extractFilenameFromDisposition(disposition, fallback) {
  if (!disposition || typeof disposition !== 'string') {
    return fallback;
  }
  const utf8Match = /filename\*=UTF-8''([^;]+)/i.exec(disposition);
  if (utf8Match?.[1]) {
    try {
      return decodeURIComponent(utf8Match[1].trim().replace(/^["']|["']$/g, ''));
    } catch {
      return fallback;
    }
  }
  const plainMatch = /filename="?([^";]+)"?/i.exec(disposition);
  if (plainMatch?.[1]) {
    return plainMatch[1].trim();
  }
  return fallback;
}

export async function extractApiErrorMessage(err, fallback) {
  const data = err?.response?.data;
  if (data && typeof data === 'object' && typeof data.message === 'string') {
    return data.message;
  }
  const isBlobLike =
    data &&
    typeof data === 'object' &&
    (data instanceof Blob ||
      typeof data.text === 'function' ||
      typeof data.arrayBuffer === 'function');
  if (isBlobLike) {
    try {
      let txt = '';
      if (typeof data.text === 'function') {
        txt = await data.text();
      } else if (typeof window !== 'undefined' && typeof window.FileReader !== 'undefined') {
        txt = await new Promise((resolve, reject) => {
          const reader = new window.FileReader();
          reader.onload = () => resolve(String(reader.result || ''));
          reader.onerror = () => reject(reader.error);
          reader.readAsText(data);
        });
      } else if (typeof globalThis.Response !== 'undefined') {
        txt = await new globalThis.Response(data).text();
      }
      if (txt) {
        const parsed = JSON.parse(txt);
        if (parsed && typeof parsed.message === 'string') {
          return parsed.message;
        }
      }
    } catch {
      // Ignore unparseable blob errors and use fallback
    }
  }
  return fallback;
}

export function triggerBlobDownload(blob, filename) {
  if (typeof window === 'undefined' || typeof document === 'undefined') {
    return;
  }
  const url = window.URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  window.setTimeout(() => {
    window.URL.revokeObjectURL(url);
  }, 1000);
}

export async function generateDatasetReport(
  datasetId,
  { datasetVersion, title, includeRawStats = true, includeInsights = true, charts = [], filters = [] } = {}
) {
  const payload = {
    includeRawStats,
    includeInsights,
    charts,
    filters,
  };
  if (datasetVersion !== undefined && datasetVersion !== null) {
    payload.datasetVersion = datasetVersion;
  }
  if (title && title.trim()) {
    payload.title = title.trim();
  }
  const response = await apiClient.post(`/api/v1/datasets/${datasetId}/reports`, payload);
  return response.data;
}

export async function listReports({ datasetId, page = 0, size = 10 } = {}) {
  const params = { page, size };
  if (datasetId) {
    params.datasetId = datasetId;
  }
  const response = await apiClient.get('/api/v1/reports', { params });
  return response.data;
}

export async function downloadReportPdf(reportId, fallbackFilename = `insightflow-report-${reportId}.pdf`) {
  const response = await apiClient.get(`/api/v1/reports/${reportId}/download`, {
    responseType: 'blob',
  });
  const disposition = response.headers?.['content-disposition'];
  const filename = extractFilenameFromDisposition(disposition, fallbackFilename);
  const blob = response.data instanceof Blob
    ? response.data
    : new Blob([response.data], { type: 'application/pdf' });
  triggerBlobDownload(blob, filename);
  return filename;
}

export async function exportDatasetSummary(
  datasetId,
  { format, datasetVersion, filters = [] }
) {
  const payload = { format, filters };
  if (datasetVersion !== undefined && datasetVersion !== null) {
    payload.datasetVersion = datasetVersion;
  }
  const response = await apiClient.post(`/api/v1/datasets/${datasetId}/exports/summary`, payload, {
    responseType: 'blob',
  });
  const disposition = response.headers?.['content-disposition'];
  const ext = format === 'json' ? 'json' : 'csv';
  const fallback = `insightflow-summary.${ext}`;
  const filename = extractFilenameFromDisposition(disposition, fallback);
  const mime = ext === 'json' ? 'application/json; charset=utf-8' : 'text/csv; charset=utf-8';
  const blob = response.data instanceof Blob
    ? response.data
    : new Blob([response.data], { type: mime });
  triggerBlobDownload(blob, filename);
  return filename;
}
