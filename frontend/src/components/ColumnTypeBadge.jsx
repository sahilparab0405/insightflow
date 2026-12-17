const TYPE_STYLES = {
  NUMERIC: 'bg-blue-500/15 text-blue-400 border-blue-500/30',
  CATEGORICAL: 'bg-emerald-500/15 text-emerald-400 border-emerald-500/30',
  DATETIME: 'bg-amber-500/15 text-amber-400 border-amber-500/30',
  BOOLEAN: 'bg-purple-500/15 text-purple-400 border-purple-500/30',
  TEXT: 'bg-slate-500/15 text-slate-300 border-slate-500/30',
};

export default function ColumnTypeBadge({ type }) {
  const normalized = (type || 'TEXT').toUpperCase();
  const style = TYPE_STYLES[normalized] || TYPE_STYLES.TEXT;

  return (
    <span
      className={`inline-flex items-center rounded-pill border px-2.5 py-0.5 text-xs font-medium ${style}`}
    >
      {normalized}
    </span>
  );
}
