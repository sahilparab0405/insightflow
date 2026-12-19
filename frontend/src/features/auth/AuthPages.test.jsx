import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import * as authApi from '../../api/authApi';
import { AuthProvider } from '../../context/AuthContext';
import { clearAuthSession } from '../../utils/authStorage';
import LoginPage from './LoginPage';
import RegisterPage from './RegisterPage';

describe('Auth Pages Validation & API Integration', () => {
  beforeEach(() => {
    clearAuthSession();
    vi.restoreAllMocks();
  });

  it('validates LoginPage fields and submits to /auth/login', async () => {
    const loginSpy = vi.spyOn(authApi, 'loginUser').mockResolvedValue({
      accessToken: 'jwt-token-1',
      tokenType: 'Bearer',
      expiresInMs: 86400000,
      user: { id: 1, email: 'student@example.com', displayName: 'Student' },
    });

    render(
      <MemoryRouter>
        <AuthProvider>
          <LoginPage />
        </AuthProvider>
      </MemoryRouter>
    );

    fireEvent.click(screen.getByRole('button', { name: 'Sign In' }));
    expect(screen.getByText('Email address is required.')).toBeInTheDocument();
    expect(screen.getByText('Password is required.')).toBeInTheDocument();
    expect(loginSpy).not.toHaveBeenCalled();

    fireEvent.change(screen.getByLabelText('Email address'), {
      target: { value: 'student@example.com' },
    });
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'password123' } });
    fireEvent.click(screen.getByRole('button', { name: 'Sign In' }));

    await waitFor(() => {
      expect(loginSpy).toHaveBeenCalledWith({
        email: 'student@example.com',
        password: 'password123',
      });
    });
  });

  it('validates RegisterPage confirmation and displays server errors', async () => {
    vi.spyOn(authApi, 'registerUser').mockRejectedValue({
      response: { data: { message: 'An account with this email address already exists.' } },
    });

    render(
      <MemoryRouter>
        <AuthProvider>
          <RegisterPage />
        </AuthProvider>
      </MemoryRouter>
    );

    fireEvent.change(screen.getByLabelText('Full name'), { target: { value: 'Aarav' } });
    fireEvent.change(screen.getByLabelText('Email address'), {
      target: { value: 'aarav@example.com' },
    });
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'secret123' } });
    fireEvent.change(screen.getByLabelText('Confirm password'), { target: { value: 'mismatch' } });
    fireEvent.click(screen.getByRole('button', { name: 'Create Account' }));

    expect(screen.getByText('Passwords do not match.')).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText('Confirm password'), { target: { value: 'secret123' } });
    fireEvent.click(screen.getByRole('button', { name: 'Create Account' }));

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(
        'An account with this email address already exists.'
      );
    });
  });

  it('shows cold-start friendly message when LoginPage encounters network timeout', async () => {
    vi.spyOn(authApi, 'loginUser').mockRejectedValue(new Error('timeout of 95000ms exceeded'));

    render(
      <MemoryRouter>
        <AuthProvider>
          <LoginPage />
        </AuthProvider>
      </MemoryRouter>
    );

    fireEvent.change(screen.getByLabelText('Email address'), {
      target: { value: 'student@example.com' },
    });
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'password123' } });
    fireEvent.click(screen.getByRole('button', { name: 'Sign In' }));

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent('The server is still waking up or unreachable');
    });
  });
});
