import { createContext, useCallback, useContext, useEffect, useState } from 'react';
import { api, registerSessionExpiredHandler } from '../api/client';
import { clearSession, getAccessToken, getRefreshToken, getStoredUser, saveSession } from '../services/authStorage';

const AuthContext = createContext(null);

export function AuthProvider({ children }) {
  const [user, setUser] = useState(() => getStoredUser());
  const [profile, setProfile] = useState(null);
  const [loading, setLoading] = useState(() => Boolean(getAccessToken()));

  const loadProfile = useCallback(async () => {
    if (!getAccessToken()) {
      setProfile(null);
      setLoading(false);
      return;
    }
    try {
      const { data } = await api.get('/api/me/profile');
      setProfile(data);
    } catch {
      setProfile(null);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    registerSessionExpiredHandler(() => {
      setUser(null);
      setProfile(null);
    });
    loadProfile();
  }, [loadProfile]);

  const login = async (email, password) => {
    const { data } = await api.post('/api/auth/login', { email, password });
    saveSession({ accessToken: data.accessToken, refreshToken: data.refreshToken, user: data.user });
    setUser(data.user);
    await loadProfile();
    return data.user;
  };

  const register = async (fullName, email, password) => {
    // Public registration never sends a client role; backend strictly assigns CUSTOMER.
    const { data } = await api.post('/api/auth/register', { fullName, email, password });
    saveSession({ accessToken: data.accessToken, refreshToken: data.refreshToken, user: data.user });
    setUser(data.user);
    await loadProfile();
    return data.user;
  };

  const logout = async () => {
    const refreshToken = getRefreshToken();
    try {
      if (refreshToken) {
        await api.post('/api/auth/logout', { refreshToken });
      }
    } catch {
      // Clear local session regardless of network outcome.
    } finally {
      clearSession();
      setUser(null);
      setProfile(null);
    }
  };

  return (
    <AuthContext.Provider value={{ user, profile, loading, login, register, logout, refreshProfile: loadProfile }}>
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be used inside AuthProvider');
  return ctx;
}
