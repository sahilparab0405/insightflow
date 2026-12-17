import { useToast } from '../context/ToastContext';

const VARIANT_CLASSES = {
  info: 'border-status-info/40 bg-surface',
  success: 'border-status-success/40 bg-surface',
  warning: 'border-status-warning/40 bg-surface',
  danger: 'border-status-danger/40 bg-surface',
};

export default function ToastViewport() {
  const { toasts, removeToast } = useToast();

  if (toasts.length === 0) return null;

  return (
    <div
      aria-live="polite"
      className="fixed bottom-4 right-4 z-50 flex w-full max-w-sm flex-col gap-2 px-4 sm:px-0"
    >
      {toasts.map((toast) => (
        <div
          key={toast.id}
          role="status"
          className={`flex items-start justify-between gap-3 rounded-card border p-3.5 shadow-lg ${
            VARIANT_CLASSES[toast.variant] || VARIANT_CLASSES.info
          }`}
        >
          <div className="text-sm">
            {toast.title && <p className="font-semibold text-ink-primary">{toast.title}</p>}
            {toast.message && <p className="mt-0.5 text-ink-secondary">{toast.message}</p>}
          </div>
          <button
            type="button"
            onClick={() => removeToast(toast.id)}
            aria-label="Dismiss notification"
            className="text-xs text-ink-muted hover:text-ink-primary"
          >
            ✕
          </button>
        </div>
      ))}
    </div>
  );
}
