export function resolveChartExportBackground() {
  if (typeof document !== 'undefined' && document.documentElement.classList.contains('dark')) {
    return '#111827';
  }
  return '#ffffff';
}

/**
 * Export an SVG chart container element as a PNG download in the browser.
 */
export function exportChartContainerAsPng(containerEl, fileName = 'insightflow-chart.png') {
  if (!containerEl) return false;
  const svg = containerEl.querySelector('svg');
  if (!svg) return false;

  const serializer = new XMLSerializer();
  const svgString = serializer.serializeToString(svg);
  const svgBlob = new Blob([svgString], { type: 'image/svg+xml;charset=utf-8' });
  const url = URL.createObjectURL(svgBlob);

  const img = new Image();
  img.onload = () => {
    const rect = svg.getBoundingClientRect();
    const width = Math.max(rect.width || 800, 400);
    const height = Math.max(rect.height || 400, 260);
    const canvas = document.createElement('canvas');
    canvas.width = width * 2;
    canvas.height = height * 2;
    const ctx = canvas.getContext('2d');
    if (ctx) {
      ctx.scale(2, 2);
      ctx.fillStyle = resolveChartExportBackground();
      ctx.fillRect(0, 0, width, height);
      ctx.drawImage(img, 0, 0, width, height);
      const pngUrl = canvas.toDataURL('image/png');
      const link = document.createElement('a');
      link.href = pngUrl;
      link.download = fileName;
      link.click();
    }
    URL.revokeObjectURL(url);
  };
  img.src = url;
  return true;
}
