import { useState } from 'react';
import { Link, Navigate, useNavigate } from 'react-router-dom';
import { useAuth } from '../../context/AuthContext';
import { validateLoginForm } from '../../utils/validation';
import { resolveAuthErrorMessage, useAuthColdStart } from './useAuthColdStart';

export default function LoginPage() {
  const navigate = useNavigate();
  const { isAuthenticated, login } = useAuth();
  const [form, setForm] = useState({ email: '', password: '' });
  const [errors, setErrors] = useState({});
  const [submitError, setSubmitError] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const slowWakeup = useAuthColdStart(submitting);

  if (isAuthenticated) {
    return <Navigate to="/datasets" replace />;
  }

  const handleChange = (field) => (e) => {
    setForm((prev) => ({ ...prev, [field]: e.target.value }));
    setErrors((prev) => ({ ...prev, [field]: undefined }));
    setSubmitError('');
  };

  const handleSubmit = async (e) => {
    e.preventDefault();
    const validationErrors = validateLoginForm(form);
    if (Object.keys(validationErrors).length > 0) {
      setErrors(validationErrors);
      setSubmitError('');
      return;
    }

    setSubmitting(true);
    setSubmitError('');
    try {
      await login({ email: form.email.trim(), password: form.password });
      navigate('/datasets', { replace: true });
    } catch (err) {
      setSubmitError(
        resolveAuthErrorMessage(err, 'Unable to sign in. Please verify your email and password.')
      );
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <main className="flex min-h-screen items-center justify-center bg-canvas px-4 py-10">
      <section className="w-full max-w-md rounded-card border border-surface-border bg-surface p-6 shadow-lg sm:p-8">
        <div className="mb-6">
          <div className="mb-3 flex items-center gap-2.5">
            <span className="flex h-8 w-8 items-center justify-center rounded-control bg-accent text-sm font-bold text-white">
              IF
            </span>
            <span className="text-sm font-semibold text-ink-primary">InsightFlow</span>
          </div>
          <h1 className="text-page text-ink-primary">Sign in to your account</h1>
          <p className="mt-1 text-sm text-ink-muted">
            Access your datasets, exploratory analyses, and reports.
          </p>
        </div>

        <form onSubmit={handleSubmit} noValidate className="space-y-4">
          <div>
            <label htmlFor="login-email" className="mb-1.5 block text-sm font-medium text-ink-secondary">
              Email address
            </label>
            <input
              id="login-email"
              type="email"
              autoComplete="email"
              value={form.email}
              onChange={handleChange('email')}
              aria-invalid={Boolean(errors.email)}
              aria-describedby={errors.email ? 'login-email-error' : undefined}
              placeholder="you@example.com"
              className="w-full rounded-control border border-surface-border bg-canvas px-3.5 py-2.5 text-sm text-ink-primary placeholder:text-ink-muted"
            />
            {errors.email && (
              <p id="login-email-error" role="alert" className="mt-1 text-xs text-status-danger">
                {errors.email}
              </p>
            )}
          </div>

          <div>
            <label htmlFor="login-password" className="mb-1.5 block text-sm font-medium text-ink-secondary">
              Password
            </label>
            <input
              id="login-password"
              type="password"
              autoComplete="current-password"
              value={form.password}
              onChange={handleChange('password')}
              aria-invalid={Boolean(errors.password)}
              aria-describedby={errors.password ? 'login-password-error' : undefined}
              placeholder="At least 8 characters"
              className="w-full rounded-control border border-surface-border bg-canvas px-3.5 py-2.5 text-sm text-ink-primary placeholder:text-ink-muted"
            />
            {errors.password && (
              <p id="login-password-error" role="alert" className="mt-1 text-xs text-status-danger">
                {errors.password}
              </p>
            )}
          </div>

          {slowWakeup && !submitError && (
            <p role="status" className="rounded-control border border-surface-border bg-canvas p-3 text-xs text-ink-muted">
              Waking up the free demo backend — your first request can take 30–60 seconds.
            </p>
          )}

          {submitError && (
            <div
              role="alert"
              className="rounded-control border border-status-danger/40 bg-status-danger/10 p-3 text-xs text-status-danger"
            >
              {submitError}
            </div>
          )}

          <button
            type="submit"
            disabled={submitting}
            className="w-full rounded-control bg-accent px-4 py-2.5 text-sm font-medium text-white transition-colors hover:bg-accent-hover disabled:opacity-50"
          >
            {submitting ? 'Signing In...' : 'Sign In'}
          </button>
        </form>

        <div className="mt-6 border-t border-surface-border pt-4 text-center text-xs text-ink-muted">
          <p>
            New to InsightFlow?{' '}
            <Link to="/register" className="font-medium text-accent hover:underline">
              Create an account
            </Link>
          </p>
        </div>
      </section>
    </main>
  );
}
