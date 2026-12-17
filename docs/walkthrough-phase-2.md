# Phase 2 Walkthrough – Frontend Foundation & UI Shell

## 1. Request & Navigation Flow
1. **Theming & Context (`src/App.jsx`):** On load, `ThemeProvider` reads `insightflow_theme` from `localStorage` (defaulting to `dark`), toggles the `dark` class on `<html>`, and switches CSS custom properties (`--color-canvas`, `--color-surface`, etc.) defined in `src/index.css` and `tailwind.config.js`. `ToastProvider` manages dismissible toast notifications across pages.
2. **Routing (`src/App.jsx`):**
   - Standalone auth pages (`/login`, `/register`) render centered auth cards without the dashboard sidebar.
   - Workspace routes (`/dashboard`, `/datasets`, `/datasets/:id`, `/reports`, `/settings`) render inside `AppLayout`, which places `Sidebar` on the left, `TopBar` at the top, and active route content in `<Outlet />`.
3. **Axios Auth & `401` Interceptor (`src/api/client.js`):**
   - Before every outgoing API call, the request interceptor checks `localStorage` for `insightflow_access_token` and attaches `Authorization: Bearer <token>`.
   - On any HTTP `401` response, the response interceptor clears the stored session (`clearAuthSession()`) and calls the registered React Router handler (`navigate('/login', { replace: true })`).
4. **Client-Side Validation (`src/utils/validation.js`):**
   - `LoginPage` and `RegisterPage` validate email syntax, password length (≥ 8 chars), name length (2–100 chars), and password confirmation *before* any network request is attempted. In Phase 2, valid submissions show an informational status message explaining that backend JWT auth connects in Phase 3.

## 2. Major Components Explained
- **`AppLayout`, `Sidebar`, `TopBar`:** Responsive shell. On desktop (`lg` ≥ 1024px), `Sidebar` stays fixed (`w-sidebar`). On mobile/tablet (`< 1024px`), `Sidebar` slides off-screen (`-translate-x-full`) and opens via the `TopBar` menu button with a dimmed backdrop.
- **`StatCard`, `EmptyState`, `LoadingSkeleton`, `ErrorBanner`:** Standardized UI states so no component shows blank screens or hardcoded fake numbers (`StatCard` displays `—` until real backend data loads).
- **`DataTable`:** Responsive horizontally-scrollable table supporting loading skeletons, retryable errors, empty states, custom cell renderers, and pagination controls (`Previous` / `Next`).
- **`UploadDropzone`:** Supports drag-and-drop, click, and keyboard (`Enter` / `Space`) selection, validating `.csv` extension, non-empty size, and the 25 MB limit client-side.
- **`FilterBar`:** Whitelisted operator dropdown (`equals`, `not_equals`, `greater`, `less`, `between`, `in_list`, `contains`, `date_range`) with removable filter chips.
- **`ChartCard` & `CorrelationHeatmap`:** `ChartCard` wraps charts with loading/error/empty states and exports embedded SVGs to PNG via HTML5 `<canvas>` (`src/utils/chartExport.js`). `CorrelationHeatmap` color-codes Pearson/Spearman matrices dynamically by correlation strength.
- **`InsightCard`, `ConfirmDialog`, `ToastViewport`:** Display deterministic insight evidence/suggestions, accessible modal delete confirmations (`role="dialog"`), and live status notifications (`aria-live="polite"`).

## 3. How to Run and Debug
- **Run tests:** `cd frontend; npm test`
- **Run linter:** `cd frontend; npm run lint`
- **Build production bundle:** `cd frontend; npm run build`
- **Start dev server:** `cd frontend; npm run dev` (open `http://localhost:5173`)
- **Debugging tip:** If theme colors do not switch, inspect `<html>` in DevTools to verify the `dark` class toggles alongside `localStorage.getItem('insightflow_theme')`.

## 4. Five Interview Questions & Short Answers (Phase 2)

1. **How does your Axios interceptor handle expired or invalid JWT tokens globally?**
   - *Answer:* We configure one shared `apiClient` instance in `src/api/client.js`. Its request interceptor reads the JWT from storage and attaches `Authorization: Bearer <token>`. Its response error interceptor catches HTTP `401`, clears stored token/user state, and invokes a React Router callback (`navigate('/login', { replace: true })`), so individual components never duplicate redirect logic.

2. **How did you organize Tailwind design tokens so both dark and light themes work cleanly?**
   - *Answer:* Semantic color names (`canvas`, `surface`, `surface-elevated`, `ink-primary`, `ink-secondary`) are defined in `tailwind.config.js` pointing to CSS custom properties in `src/index.css`. Toggling `.dark` on `<html>` updates all variables simultaneously without changing component utility classes.

3. **Why does InsightFlow avoid hardcoded numbers on the Dashboard during UI scaffolding?**
   - *Answer:* Showing fake numbers like "12 Datasets" risks leaving misleading placeholder data behind. Every `StatCard`, `DataTable`, `ChartCard`, and `CorrelationHeatmap` supports explicit loading, error, and empty states (`—` or `EmptyState`) until real backend endpoints populate them.

4. **How do you make the sidebar and data tables usable across mobile, tablet, and desktop widths?**
   - *Answer:* `Sidebar` uses Tailwind responsive classes (`-translate-x-full` fixed drawer below `lg`, static `w-sidebar` on `lg+`) toggled by an accessible hamburger button in `TopBar`. `DataTable` and `CorrelationHeatmap` wrap tables in `overflow-x-auto` containers so wide datasets scroll cleanly without breaking mobile page layout.

5. **How does `ChartCard` export charts as PNG directly in the browser without a backend call?**
   - *Answer:* Recharts renders charts as inline `<svg>` elements. `exportChartContainerAsPng()` serializes the `<svg>` DOM node into a Blob URL, draws it onto an offscreen 2× scaled HTML5 `<canvas>`, and triggers a `.png` download via `canvas.toDataURL('image/png')`.
