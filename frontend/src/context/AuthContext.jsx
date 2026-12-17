import { createContext, useCallback, useContext, useEffect, useState } from 'react';
import { fetchCurrentUser, loginUser, registerUser } from '../api/authApi';
import {
  clearAuthSession,
  getAuthToken,
  getStoredUser,
  setAuthToken,
  setStoredUser,
} from '../utils/authStorage';

const AuthContext = createContext(null);

export function AuthProvider({ children }) {
  const [user, setUser] = useState(() => (getAuthToken() ? getStoredUser() : null));
  const [loading, setLoading] = useState(() => Boolean(getAuthToken()));

  useEffect(() => {
    const token = getAuthToken();
    if (!token) {
      setLoading(false);
      return;
    }

    let active = true;
    fetchCurrentUser()
      .then((profile) => {
        if (active) {
          setUser(profile);
          setStoredUser(profile);
        }
      })
      .catch(() => {
        if (active) {
          clearAuthSession();
          setUser(null);
        }
      })
      .finally(() => {
        if (active) setLoading(false);
      });

    return () => {
      active = false;
    };
  }, []);

  const persistSession = useCallback((authResponse) => {
    setAuthToken(authResponse.accessToken);
    setStoredUser(authResponse.user);
    setUser(authResponse.user);
    return authResponse.user;
  }, []);

  const login = useCallback(
    async ({ email, password }) => {
      const data = await loginUser({ email, password });
      return persistSession(data);
    },
    [persistSession]
  );

  const register = useCallback(
    async ({ displayName, email, password }) => {
      const data = await registerUser({ displayName, email, password });
      return persistSession(data);
    },
    [persistSession]
  );

  const logout = useCallback(() => {
    clearAuthSession();
    setUser(null);
  }, []);

  return (
    <AuthContext.Provider
      value={{
        user,
        isAuthenticated: Boolean(user && getAuthToken()),
        loading,
        login,
        register,
        logout,
      }}
    >
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used within AuthProvider');
  }
  return ctx;
}
