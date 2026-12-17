/** @type {import('tailwindcss').Config} */
export default {
  darkMode: 'class',
  content: ['./index.html', './src/**/*.{js,jsx}'],
  theme: {
    extend: {
      colors: {
        canvas: 'var(--color-canvas)',
        surface: {
          DEFAULT: 'var(--color-surface)',
          elevated: 'var(--color-surface-elevated)',
          border: 'var(--color-border)',
        },
        ink: {
          primary: 'var(--color-ink-primary)',
          secondary: 'var(--color-ink-secondary)',
          muted: 'var(--color-ink-muted)',
        },
        accent: {
          DEFAULT: '#2563eb',
          hover: '#1d4ed8',
          soft: 'var(--color-accent-soft)',
        },
        status: {
          info: '#0ea5e9',
          success: '#10b981',
          warning: '#f59e0b',
          danger: '#ef4444',
        },
      },
      spacing: {
        sidebar: '15.5rem',
        topbar: '4rem',
        section: '1.5rem',
      },
      borderRadius: {
        card: '0.75rem',
        control: '0.5rem',
        pill: '9999px',
      },
      fontSize: {
        page: ['1.5rem', { lineHeight: '2rem', fontWeight: '600' }],
        section: ['1.125rem', { lineHeight: '1.625rem', fontWeight: '600' }],
        card: ['0.9375rem', { lineHeight: '1.375rem', fontWeight: '600' }],
        caption: ['0.75rem', { lineHeight: '1.125rem', fontWeight: '500' }],
      },
      fontFamily: {
        sans: ['Inter', 'system-ui', '-apple-system', 'Segoe UI', 'Roboto', 'sans-serif'],
        mono: ['JetBrains Mono', 'ui-monospace', 'SFMono-Regular', 'Menlo', 'monospace'],
      },
    },
  },
  plugins: [],
};
