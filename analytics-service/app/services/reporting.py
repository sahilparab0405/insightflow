import io
import re
import threading
from datetime import datetime, timezone
from pathlib import Path
from typing import Any
from xml.sax.saxutils import escape as xml_escape

from matplotlib.backends.backend_agg import FigureCanvasAgg
from matplotlib.figure import Figure
from reportlab.lib import colors
from reportlab.lib.pagesizes import letter
from reportlab.lib.styles import ParagraphStyle, getSampleStyleSheet
from reportlab.lib.units import inch
from reportlab.platypus import Image as RLImage
from reportlab.platypus import Paragraph, SimpleDocTemplate, Spacer, Table, TableStyle

from app.schemas.charts import ChartResponseSchema, InternalChartRequest
from app.schemas.eda import InternalEdaRequest
from app.schemas.insights import InternalInsightsRequest
from app.schemas.reports import InternalReportRequest
from app.services.charts import build_chart_data
from app.services.filtering import apply_filters
from app.services.insights import generate_insights
from app.services.parsing import ParsedCsv, parse_and_validate_csv
from app.services.profiling import profile_dataset
from app.services.statistics import compute_eda

# Shared lock protects concurrent Matplotlib figure rendering across FastAPI worker threads.
_MATPLOTLIB_RENDER_LOCK = threading.RLock()

_CTRL_CHARS_RE = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]")

_PALETTE = [
    "#0f766e",
    "#0369a1",
    "#b45309",
    "#be123c",
    "#4338ca",
    "#15803d",
    "#7e22ce",
    "#c2410c",
]


def escape_pdf_text(value: Any, max_len: int = 1200) -> str:
    """Escape untrusted text safely before inserting into ReportLab Paragraphs or Tables."""
    if value is None:
        return ""
    text = str(value)
    text = _CTRL_CHARS_RE.sub(" ", text).replace("\r\n", "\n").replace("\r", "\n").replace("\t", " ")
    if len(text) > max_len:
        text = text[: max_len - 3] + "..."
    escaped = xml_escape(text, entities={'"': "&quot;", "'": "&#39;"})
    return escaped.replace("\n", "<br/>")


def _fmt_opt(value: float | int | None) -> str:
    if value is None:
        return "-"
    if isinstance(value, float):
        if value.is_integer() and abs(value) < 1e12:
            return str(int(value))
        return f"{value:.4g}"
    return str(value)


def _render_chart_png(chart_data: ChartResponseSchema) -> bytes | None:
    """Render a ChartResponseSchema into PNG bytes using per-request Figure + FigureCanvasAgg."""
    if chart_data.chartType == "box":
        if not chart_data.boxSummaries:
            return None
    elif not chart_data.data:
        return None

    with _MATPLOTLIB_RENDER_LOCK:
        fig = Figure(figsize=(6.8, 3.3), dpi=140)
        canvas = FigureCanvasAgg(fig)
        buf = io.BytesIO()
        try:
            ax = fig.add_subplot(111)
            ctype = chart_data.chartType
            title = (
                f"{ctype.title()}: {chart_data.xColumn}"
                + (f" vs {chart_data.yColumn}" if chart_data.yColumn else "")
            )
            ax.set_title(title[:80], fontsize=10, fontweight="bold", pad=10)

            if ctype in ("bar", "histogram"):
                labels = [str(item.get("label", ""))[:20] for item in chart_data.data]
                vals = [float(item.get("value", 0.0)) for item in chart_data.data]
                positions = list(range(len(labels)))
                ax.bar(positions, vals, color=_PALETTE[0], width=0.68, edgecolor="#115e59", linewidth=0.5)
                ax.set_xticks(positions)
                rotation = 32 if len(labels) > 4 else 0
                ha = "right" if rotation else "center"
                ax.set_xticklabels(labels, fontsize=7.5, rotation=rotation, ha=ha)
                ax.set_ylabel("Count" if ctype == "histogram" else chart_data.aggregation.title(), fontsize=8.5)
                ax.grid(axis="y", linestyle="--", alpha=0.35)
            elif ctype == "line":
                labels = [str(item.get("label", "")) for item in chart_data.data]
                vals = [float(item.get("value", 0.0)) for item in chart_data.data]
                positions = list(range(len(vals)))
                ax.plot(positions, vals, color=_PALETTE[1], marker="o" if len(vals) <= 30 else None, linewidth=1.8)
                if len(labels) <= 10:
                    step = 1
                else:
                    step = max(1, len(labels) // 8)
                tick_idx = positions[::step]
                ax.set_xticks(tick_idx)
                ax.set_xticklabels([labels[i][:16] for i in tick_idx], fontsize=7.5, rotation=28, ha="right")
                ax.set_ylabel(chart_data.aggregation.title(), fontsize=8.5)
                ax.grid(True, linestyle="--", alpha=0.35)
            elif ctype == "scatter":
                xs = [float(item["x"]) for item in chart_data.data]
                ys = [float(item["y"]) for item in chart_data.data]
                ax.scatter(xs, ys, color=_PALETTE[4], alpha=0.72, s=22)
                ax.set_xlabel(chart_data.xColumn[:40], fontsize=8.5)
                ax.set_ylabel((chart_data.yColumn or "")[:40], fontsize=8.5)
                ax.grid(True, linestyle="--", alpha=0.35)
            elif ctype in ("pie", "donut"):
                labels = [str(item.get("label", ""))[:18] for item in chart_data.data]
                vals = [max(0.0, float(item.get("value", 0.0))) for item in chart_data.data]
                if sum(vals) <= 0:
                    return None
                wedgeprops = {"width": 0.45, "edgecolor": "white"} if ctype == "donut" else {"edgecolor": "white"}
                pie_colors = [_PALETTE[i % len(_PALETTE)] for i in range(len(labels))]
                ax.pie(vals, labels=labels, autopct="%1.1f%%", startangle=90, colors=pie_colors, textprops={"fontsize": 7.5}, wedgeprops=wedgeprops)
                ax.axis("equal")
            elif ctype == "box":
                stats = [
                    {
                        "label": bs.group[:18],
                        "med": bs.median,
                        "q1": bs.q1,
                        "q3": bs.q3,
                        "whislo": bs.min,
                        "whishi": bs.max,
                        "fliers": [],
                    }
                    for bs in chart_data.boxSummaries
                ]
                ax.bxp(stats, showfliers=False)
                ax.set_ylabel((chart_data.yColumn or chart_data.xColumn)[:40], fontsize=8.5)
                if len(stats) > 4:
                    for tick in ax.get_xticklabels():
                        tick.set_rotation(25)
                        tick.set_horizontalalignment("right")
                ax.grid(axis="y", linestyle="--", alpha=0.35)

            fig.tight_layout()
            canvas.draw()
            fig.savefig(buf, format="png", dpi=140)
            return buf.getvalue()
        finally:
            fig.clear()
            buf.close()


def _select_default_charts(
    dataset_id: str,
    payload: InternalReportRequest,
    eda: Any,
    profile: Any,
    file_path: Path,
    *,
    max_file_size_mb: int,
    max_rows: int,
    max_columns: int,
    max_filters: int,
    parsed_csv: ParsedCsv | None = None,
    column_types: dict[str, str] | None = None,
    filtered_df: Any = None,
) -> tuple[list[tuple[str, ChartResponseSchema]], list[str]]:
    """Select deterministic default numeric & categorical charts or explanatory notes."""
    non_id_cols = {c.name for c in profile.columns if not c.isIdLike}
    rendered: list[tuple[str, ChartResponseSchema]] = []
    notes: list[str] = []

    suitable_numeric = next(
        (n.column for n in eda.numericStats if n.column in non_id_cols and n.count > 0 and n.min != n.max),
        None,
    )
    if suitable_numeric is None:
        suitable_numeric = next(
            (n.column for n in eda.numericStats if n.column in non_id_cols and n.count > 0),
            None,
        )

    if suitable_numeric is not None:
        hist_res = build_chart_data(
            dataset_id,
            InternalChartRequest(
                user_id=payload.user_id,
                dataset_version=payload.dataset_version,
                stored_name=payload.stored_name,
                chart_type="histogram",
                x_column=suitable_numeric,
                y_column=None,
                aggregation="count",
                bins=12,
                filters=payload.filters,
            ),
            file_path,
            max_file_size_mb=max_file_size_mb,
            max_rows=max_rows,
            max_columns=max_columns,
            max_filters=max_filters,
            parsed_csv=parsed_csv,
            column_types=column_types,
            filtered_df=filtered_df,
        )
        rendered.append((f"Distribution of numeric column '{suitable_numeric}'", hist_res))
    else:
        notes.append("Default numeric histogram omitted: no suitable non-ID numeric column with valid observations was found.")

    suitable_cat = next(
        (c.column for c in eda.categoricalStats if c.column in non_id_cols and c.count > 0),
        None,
    )
    if suitable_cat is not None:
        bar_res = build_chart_data(
            dataset_id,
            InternalChartRequest(
                user_id=payload.user_id,
                dataset_version=payload.dataset_version,
                stored_name=payload.stored_name,
                chart_type="bar",
                x_column=suitable_cat,
                y_column=None,
                aggregation="count",
                filters=payload.filters,
            ),
            file_path,
            max_file_size_mb=max_file_size_mb,
            max_rows=max_rows,
            max_columns=max_columns,
            max_filters=max_filters,
            parsed_csv=parsed_csv,
            column_types=column_types,
            filtered_df=filtered_df,
        )
        rendered.append((f"Category breakdown of '{suitable_cat}'", bar_res))
    else:
        notes.append("Default categorical bar chart omitted: no suitable categorical column with valid observations was found.")

    return rendered, notes


def build_pdf_report(
    dataset_id: str,
    payload: InternalReportRequest,
    file_path: Path,
    *,
    max_file_size_mb: int,
    max_rows: int,
    max_columns: int,
    max_filters: int = 20,
    max_correlation_columns: int = 25,
) -> bytes:
    """Build a multi-section PDF report with escaped text, Matplotlib PNGs, and fresh insights."""
    parsed = parse_and_validate_csv(
        file_path,
        max_file_size_mb=max_file_size_mb,
        max_rows=max_rows,
        max_columns=max_columns,
    )
    profile = profile_dataset(
        dataset_id,
        payload.dataset_version,
        file_path,
        max_file_size_mb=max_file_size_mb,
        max_rows=max_rows,
        max_columns=max_columns,
        parsed_csv=parsed,
    )
    column_meta = [(c.name, c.detectedType, c.isIdLike) for c in profile.columns]
    type_map = {c.name: c.detectedType for c in profile.columns}
    filtered_df = apply_filters(
        parsed.dataframe, payload.filters, max_filters=max_filters, type_cache=type_map
    )
    eda = compute_eda(
        dataset_id,
        InternalEdaRequest(
            user_id=payload.user_id,
            dataset_version=payload.dataset_version,
            stored_name=payload.stored_name,
            correlation_method="pearson",
            filters=payload.filters,
        ),
        file_path,
        max_file_size_mb=max_file_size_mb,
        max_rows=max_rows,
        max_columns=max_columns,
        max_filters=max_filters,
        max_correlation_columns=max_correlation_columns,
        parsed_csv=parsed,
        column_meta=column_meta,
        filtered_df=filtered_df,
    )
    insights_res = (
        generate_insights(
            dataset_id,
            InternalInsightsRequest(
                user_id=payload.user_id,
                dataset_version=payload.dataset_version,
                stored_name=payload.stored_name,
                filters=payload.filters,
            ),
            file_path,
            max_file_size_mb=max_file_size_mb,
            max_rows=max_rows,
            max_columns=max_columns,
            max_filters=max_filters,
            parsed_csv=parsed,
            column_meta=column_meta,
            filtered_df=filtered_df,
        )
        if payload.include_insights
        else None
    )

    chart_items: list[tuple[str, ChartResponseSchema]] = []
    chart_notes: list[str] = []
    if payload.charts:
        for spec in payload.charts:
            ch = build_chart_data(
                dataset_id,
                InternalChartRequest(
                    user_id=payload.user_id,
                    dataset_version=payload.dataset_version,
                    stored_name=payload.stored_name,
                    chart_type=spec.chart_type,
                    x_column=spec.x_column,
                    y_column=spec.y_column,
                    aggregation=spec.aggregation,
                    bins=spec.bins,
                    filters=payload.filters,
                ),
                file_path,
                max_file_size_mb=max_file_size_mb,
                max_rows=max_rows,
                max_columns=max_columns,
                max_filters=max_filters,
                parsed_csv=parsed,
                column_types=type_map,
                filtered_df=filtered_df,
            )
            caption = f"{spec.chart_type.title()} chart of '{spec.x_column}'" + (
                f" vs '{spec.y_column}'" if spec.y_column else ""
            )
            chart_items.append((caption, ch))
    elif payload.include_raw_stats:
        chart_items, chart_notes = _select_default_charts(
            dataset_id,
            payload,
            eda,
            profile,
            file_path,
            max_file_size_mb=max_file_size_mb,
            max_rows=max_rows,
            max_columns=max_columns,
            max_filters=max_filters,
            parsed_csv=parsed,
            column_types=type_map,
            filtered_df=filtered_df,
        )
    else:
        chart_notes.append("No charts requested for this report.")

    styles = getSampleStyleSheet()
    title_style = ParagraphStyle(
        "ReportTitle",
        parent=styles["Title"],
        fontSize=18,
        leading=22,
        textColor=colors.HexColor("#0f172a"),
        spaceAfter=6,
    )
    h2_style = ParagraphStyle(
        "SectionHeading",
        parent=styles["Heading2"],
        fontSize=13,
        leading=16,
        textColor=colors.HexColor("#0f766e"),
        spaceBefore=12,
        spaceAfter=6,
    )
    body_style = ParagraphStyle(
        "BodySmall",
        parent=styles["BodyText"],
        fontSize=9,
        leading=12,
        textColor=colors.HexColor("#1e293b"),
    )
    cell_style = ParagraphStyle(
        "CellText",
        parent=styles["BodyText"],
        fontSize=8,
        leading=10,
        textColor=colors.HexColor("#1e293b"),
    )

    def _p(text: Any, style: ParagraphStyle = cell_style, max_len: int = 800) -> Paragraph:
        return Paragraph(escape_pdf_text(text, max_len=max_len), style)

    def _styled_table(rows: list[list[Any]], col_widths: list[float]) -> Table:
        tbl = Table(rows, colWidths=col_widths, repeatRows=1)
        tbl.setStyle(
            TableStyle(
                [
                    ("BACKGROUND", (0, 0), (-1, 0), colors.HexColor("#0f766e")),
                    ("TEXTCOLOR", (0, 0), (-1, 0), colors.white),
                    ("FONTNAME", (0, 0), (-1, 0), "Helvetica-Bold"),
                    ("FONTSIZE", (0, 0), (-1, 0), 8),
                    ("ROWBACKGROUNDS", (0, 1), (-1, -1), [colors.white, colors.HexColor("#f8fafc")]),
                    ("GRID", (0, 0), (-1, -1), 0.4, colors.HexColor("#cbd5e1")),
                    ("VALIGN", (0, 0), (-1, -1), "TOP"),
                    ("LEFTPADDING", (0, 0), (-1, -1), 5),
                    ("RIGHTPADDING", (0, 0), (-1, -1), 5),
                    ("TOPPADDING", (0, 0), (-1, -1), 4),
                    ("BOTTOMPADDING", (0, 0), (-1, -1), 4),
                ]
            )
        )
        return tbl

    report_title = (payload.title or "").strip() or f"InsightFlow Analysis Report - {payload.dataset_name}"
    generated_ts = datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M UTC")

    story: list[Any] = [
        _p(report_title, style=title_style, max_len=250),
        _p(
            f"Dataset: {payload.dataset_name} (v{payload.dataset_version}) | Generated: {generated_ts}",
            style=body_style,
            max_len=350,
        ),
        _p(
            f"Rows before filter: {eda.totalRowsBeforeFilter} | Rows analyzed: {eda.filteredRowCount} | "
            f"Columns: {profile.columnCount} | Duplicate rows: {eda.duplicateRowCount}",
            style=body_style,
            max_len=350,
        ),
        Spacer(1, 0.1 * inch),
    ]

    if payload.filters:
        filter_rows = [[_p("Column"), _p("Operator"), _p("Value")]]
        for f in payload.filters:
            filter_rows.append([_p(f.column), _p(f.operator), _p(f.value if f.value is not None else "")])
        story.append(_p("Active Filters Applied", style=h2_style))
        story.append(_styled_table(filter_rows, [2.2 * inch, 1.5 * inch, 3.1 * inch]))
    else:
        story.append(_p("Filters: None (full active version snapshot analyzed).", style=body_style))

    # Column Profile section
    story.append(_p("Dataset Overview & Column Profile", style=h2_style))
    prof_rows = [[_p("Column"), _p("Type"), _p("Missing"), _p("Unique"), _p("ID-Like")]]
    for c in profile.columns:
        prof_rows.append(
            [
                _p(c.name, max_len=120),
                _p(c.detectedType),
                _p(c.missingCount),
                _p(c.uniqueCount),
                _p("Yes (excluded)" if c.isIdLike else "No"),
            ]
        )
    story.append(_styled_table(prof_rows, [2.4 * inch, 1.2 * inch, 1.0 * inch, 1.0 * inch, 1.2 * inch]))

    # Raw Stats & Correlations section
    if payload.include_raw_stats:
        story.append(_p("Numeric Column Summary", style=h2_style))
        if eda.numericStats:
            num_rows = [[_p("Column"), _p("Count"), _p("Mean"), _p("Median"), _p("Std Dev"), _p("IQR"), _p("Outliers")]]
            for n in eda.numericStats:
                num_rows.append(
                    [
                        _p(n.column, max_len=100),
                        _p(n.count),
                        _p(_fmt_opt(n.mean)),
                        _p(_fmt_opt(n.median)),
                        _p(_fmt_opt(n.stdDev)),
                        _p(_fmt_opt(n.iqr)),
                        _p(f"{n.outlierCount} ({_fmt_opt(n.outlierPercent)}%)"),
                    ]
                )
            story.append(_styled_table(num_rows, [1.7 * inch, 0.7 * inch, 0.85 * inch, 0.85 * inch, 0.9 * inch, 0.8 * inch, 1.0 * inch]))
        else:
            story.append(_p("No numeric non-ID columns available in this dataset.", style=body_style))

        story.append(_p("Categorical Column Summary", style=h2_style))
        if eda.categoricalStats:
            cat_rows = [[_p("Column"), _p("Count"), _p("Unique"), _p("Top Categories")]]
            for c in eda.categoricalStats:
                tops = ", ".join(f"{t.value} ({t.count}, {t.percent}%)" for t in c.topCategories[:3]) or "-"
                cat_rows.append([_p(c.column, max_len=100), _p(c.count), _p(c.uniqueCount), _p(tops, max_len=300)])
            story.append(_styled_table(cat_rows, [1.8 * inch, 0.8 * inch, 0.8 * inch, 3.4 * inch]))
        else:
            story.append(_p("No categorical columns available in this dataset.", style=body_style))

        corr = eda.correlation
        story.append(_p("Key Correlations (Pearson)", style=h2_style))
        corr_pairs: list[tuple[float, str, str, float]] = []
        for i in range(len(corr.columns)):
            for j in range(i + 1, len(corr.columns)):
                val = corr.matrix[i][j]
                if val is not None:
                    corr_pairs.append((abs(val), corr.columns[i], corr.columns[j], val))
        corr_pairs.sort(key=lambda item: (-item[0], item[1], item[2]))
        if corr_pairs:
            c_rows = [[_p("Column A"), _p("Column B"), _p("Pearson r"), _p("Note")]]
            for _, c1, c2, r_val in corr_pairs[:12]:
                c_rows.append([_p(c1, max_len=100), _p(c2, max_len=100), _p(f"{r_val:.4f}"), _p("Correlation does not establish causation")])
            story.append(_styled_table(c_rows, [1.7 * inch, 1.7 * inch, 0.9 * inch, 2.5 * inch]))
        else:
            story.append(_p("Fewer than two eligible numeric columns for Pearson correlation.", style=body_style))

    # Charts section
    story.append(_p("Visualizations", style=h2_style))
    for caption, ch in chart_items:
        png_bytes = _render_chart_png(ch)
        if png_bytes:
            img_stream = io.BytesIO(png_bytes)
            rl_img = RLImage(img_stream, width=6.5 * inch, height=3.15 * inch)
            story.append(_p(caption, style=body_style, max_len=200))
            story.append(Spacer(1, 0.04 * inch))
            story.append(rl_img)
            story.append(Spacer(1, 0.1 * inch))
        else:
            story.append(_p(f"{caption}: no non-missing data points matched current filters.", style=body_style, max_len=250))

    for note in chart_notes:
        story.append(_p(note, style=body_style, max_len=300))

    # Deterministic Insights section
    if payload.include_insights and insights_res is not None:
        story.append(_p("Deterministic Insights & Recommendations", style=h2_style))
        if insights_res.excludedIdColumns:
            story.append(
                _p(
                    "Excluded ID-like columns: " + ", ".join(insights_res.excludedIdColumns),
                    style=body_style,
                    max_len=400,
                )
            )
        if insights_res.insights:
            ins_rows = [[_p("Severity"), _p("Finding"), _p("Affected Columns"), _p("Suggested Action")]]
            for ins in insights_res.insights:
                cols_txt = ", ".join(ins.columns) if ins.columns else "Dataset"
                ins_rows.append(
                    [
                        _p(ins.severity),
                        _p(f"{ins.title}: {ins.description}", max_len=450),
                        _p(cols_txt, max_len=150),
                        _p(ins.suggestion, max_len=350),
                    ]
                )
            story.append(_styled_table(ins_rows, [0.85 * inch, 2.75 * inch, 1.3 * inch, 1.9 * inch]))
        else:
            story.append(_p("No data quality or statistical anomalies met insight thresholds.", style=body_style))

    pdf_buf = io.BytesIO()
    try:
        doc = SimpleDocTemplate(
            pdf_buf,
            pagesize=letter,
            leftMargin=0.75 * inch,
            rightMargin=0.75 * inch,
            topMargin=0.65 * inch,
            bottomMargin=0.65 * inch,
            title=report_title[:120],
        )
        doc.build(story)
        return pdf_buf.getvalue()
    finally:
        pdf_buf.close()
