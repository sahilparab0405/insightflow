import { useState } from 'react';
import { Outlet, useLocation } from 'react-router-dom';
import Sidebar from './Sidebar';
import TopBar from './TopBar';
import ToastViewport from './ToastViewport';

function resolveTitle(pathname) {
  if (pathname.startsWith('/datasets/')) return 'Dataset Workspace';
  if (pathname.startsWith('/datasets')) return 'Datasets';
  if (pathname.startsWith('/reports')) return 'Reports History';
  if (pathname.startsWith('/settings')) return 'Settings';
  return 'Dashboard';
}

export default function AppLayout() {
  const [sidebarOpen, setSidebarOpen] = useState(false);
  const location = useLocation();
  const title = resolveTitle(location.pathname);

  return (
    <div className="flex min-h-screen bg-canvas text-ink-primary">
      <Sidebar isOpen={sidebarOpen} onClose={() => setSidebarOpen(false)} />

      <div className="flex min-w-0 flex-1 flex-col">
        <TopBar title={title} onOpenMenu={() => setSidebarOpen(true)} />
        <main className="mx-auto w-full max-w-7xl flex-1 p-4 sm:p-6">
          <Outlet />
        </main>
      </div>

      <ToastViewport />
    </div>
  );
}
