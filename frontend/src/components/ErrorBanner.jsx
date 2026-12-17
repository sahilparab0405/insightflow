export default function ErrorBanner({ title = 'Something went wrong', message, onRetry }) {
  if (!message) return null;

  return (
    <div
      role="alert"
      className="flex flex-col justify-between gap-3 rounded-card border border-status-danger/40 bg-status-danger/10 p-4 text-sm sm:flex-row sm:items-center"
    >
      <div>
        <p className="font-semibold text-status-danger">{title}</p>
        <p className="mt-0.5 text-ink-secondary">{message}</p>
      </div>
      {onRetry && (
        <button
          type="button"
          onClick={onRetry}
          className="self-start rounded-control border border-status-danger/50 px-3 py-1.5 text-xs font-medium text-status-danger hover:bg-status-danger/10 sm:self-auto"
        >
          Try again
        </button>
      )}
    </div>
  );
}
